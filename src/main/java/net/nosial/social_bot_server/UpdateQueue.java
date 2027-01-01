package net.nosial.social_bot_server;

import net.nosial.socialbox.enums.StandardError;
import net.nosial.socialbox.exceptions.SocialboxException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

final class UpdateQueue
{
    static final int MAX_MEMORY = 1_000;
    private static final long MAX_MEMORY_CHARACTERS = 1024 * 1024;
    private static final long MAX_PAGE_CHARACTERS = 4L * 1024 * 1024;
    private static final long REPEATS_EXPECTED = TimeUnit.MINUTES.toMillis(15);

    private final long tokenId;
    private final UpdateStore store;
    private final Object adding = new Object();
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = this.lock.newCondition();
    private final ArrayDeque<UpdateStore.Update> memory = new ArrayDeque<>();
    private final long started = System.currentTimeMillis();
    private Set<String> stored;
    private long memoryCharacters;
    private long memoryAfter;
    private long last;
    private long confirmed;
    private long polls;
    private boolean ended;

    /**
     * The answer to a poll.
     *
     * @param items The updates, oldest first.
     * @param cursor The last update looked at, which the next poll names as {@code after}.
     * @param more Whether later updates are there already.
     */
    record Page(List<UpdateStore.Update> items, long cursor, boolean more)
    {
    }

    /**
     * What one look at the queue found.
     *
     * @param updates The updates, oldest first.
     * @param gone If there are no updates, none are left up to this one.
     * @param over Whether waiting is over.
     */
    private record Read(List<UpdateStore.Update> updates, long gone, boolean over)
    {
    }

    /**
     * Opens the queue of a bot where it stands in the store.
     *
     * @param tokenId The bot's token.
     * @param store Where the updates are kept.
     */
    UpdateQueue(long tokenId, UpdateStore store)
    {
        this.tokenId = tokenId;
        this.store = store;
        UpdateStore.Position position = store.position(tokenId);
        this.last = position.last();
        this.confirmed = position.confirmed();
        this.memoryAfter = this.last;
        this.stored = store.keys(tokenId);
    }

    /**
     * Stores an update and wakes a waiting poll. One that is stored already is dropped.
     *
     * @param key Identifies the event, however often it is offered.
     * @param type The type.
     * @param payload The update as a JSON object.
     */
    void add(String key, String type, String payload)
    {
        // One at a time, so an id is never visible before a lower one is
        synchronized(this.adding)
        {
            if(this.stored != null)
            {
                if(this.stored.contains(key))
                {
                    return;
                }

                if(System.currentTimeMillis() - this.started > REPEATS_EXPECTED)
                {
                    this.stored = null;
                }
            }

            UpdateStore.Update update = new UpdateStore.Update(this.last + 1, type, payload);
            this.store.add(this.tokenId, key, update);
            this.lock.lock();
            try
            {
                this.last = update.id();
                this.memory.add(update);
                this.memoryCharacters += payload.length();
                while(this.memory.size() > MAX_MEMORY || (this.memoryCharacters > MAX_MEMORY_CHARACTERS && this.memory.size() > 1))
                {
                    this.forgetOldest();
                }

                this.changed.signalAll();
            }
            finally
            {
                this.lock.unlock();
            }
        }
    }

    /**
     * Drops the oldest update from memory. The caller holds the lock.
     */
    private void forgetOldest()
    {
        UpdateStore.Update oldest = this.memory.remove();
        this.memoryCharacters -= oldest.payload().length();
        this.memoryAfter = oldest.id();
    }

    /**
     * Returns the updates after one, waiting for some if there are none, and confirms everything up to it. It ends a
     * poll that waits already.
     *
     * @param after The last update the bot handled, null to continue after the last confirmed one.
     * @param limit The most updates.
     * @param waitMillis How long to wait, in milliseconds.
     * @param types The types wanted, empty for all. Others are skipped, and confirmed with the cursor.
     * @return The page, empty if nothing arrived in time.
     * @throws SocialboxException With CONFLICT if another poll took over.
     * @throws InterruptedException If interrupted while waiting.
     */
    Page poll(Long after, int limit, long waitMillis, Set<String> types) throws InterruptedException
    {
        long poll;
        long cursor;
        boolean confirms;
        this.lock.lock();
        try
        {
            poll = ++this.polls;
            this.changed.signalAll();
            // An id never given out would hide everything until the queue reached it
            cursor = after == null ? this.confirmed : Math.clamp(after, this.confirmed, this.last);
            confirms = cursor > this.confirmed;
            this.confirmed = cursor;
            while(!this.memory.isEmpty() && this.memory.peek().id() <= cursor)
            {
                this.forgetOldest();
            }
        }
        finally
        {
            this.lock.unlock();
        }

        if(confirms)
        {
            this.store.confirm(this.tokenId, cursor);
        }

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMillis);
        List<UpdateStore.Update> found = new ArrayList<>();
        long characters = 0;
        while(true)
        {
            Read read = this.await(poll, cursor, limit, found.isEmpty() ? deadline : 0);
            for(UpdateStore.Update update : read.updates())
            {
                boolean wanted = types.isEmpty() || types.contains(update.type());
                if(wanted && !found.isEmpty() && characters + update.payload().length() > MAX_PAGE_CHARACTERS)
                {
                    return new Page(found, cursor, true);
                }

                cursor = update.id();
                if(wanted)
                {
                    found.add(update);
                    characters += update.payload().length();
                }

                if(found.size() >= limit)
                {
                    break;
                }
            }

            if(read.updates().isEmpty())
            {
                // Whatever was here expired
                cursor = Math.max(cursor, read.gone());
            }

            // Skipped types leave room for more, and an empty page waits on
            if(read.over() || found.size() >= limit)
            {
                this.lock.lock();
                try
                {
                    return new Page(found, cursor, this.last > cursor);
                }
                finally
                {
                    this.lock.unlock();
                }
            }
        }
    }

    /**
     * Returns updates after an id, waiting until there are some, the deadline passes or polls end.
     *
     * @param poll The number of the poll, which a later one takes over from.
     * @param after The id.
     * @param limit The most updates.
     * @param deadline When to stop waiting, as {@link System#nanoTime()} tells it, 0 for no wait.
     * @return What was found.
     * @throws SocialboxException With CONFLICT if another poll took over.
     * @throws InterruptedException If interrupted while waiting.
     */
    private Read await(long poll, long after, int limit, long deadline) throws InterruptedException
    {
        long memoryAfter;
        this.lock.lock();
        try
        {
            while(this.last <= after)
            {
                if(this.polls != poll)
                {
                    throw new SocialboxException(StandardError.CONFLICT, "Another updatesPoll took over");
                }

                long remaining = deadline == 0 ? 0 : deadline - System.nanoTime();
                if(this.ended || remaining <= 0)
                {
                    return new Read(List.of(), 0, true);
                }

                this.changed.awaitNanos(remaining);
            }

            if(this.polls != poll)
            {
                throw new SocialboxException(StandardError.CONFLICT, "Another updatesPoll took over");
            }

            if(after >= this.memoryAfter)
            {
                return new Read(this.memory.stream().filter(update -> update.id() > after).limit(limit).toList(), after, false);
            }

            memoryAfter = this.memoryAfter;
        }
        finally
        {
            this.lock.unlock();
        }

        return new Read(this.store.read(this.tokenId, after, limit), memoryAfter, false);
    }

    /**
     * Ends a waiting poll as if another one took over.
     */
    void takeOver()
    {
        this.lock.lock();
        try
        {
            this.polls++;
            this.changed.signalAll();
        }
        finally
        {
            this.lock.unlock();
        }
    }

    /**
     * Ends waiting polls with an empty page, and keeps later ones from waiting.
     */
    void end()
    {
        this.lock.lock();
        try
        {
            this.ended = true;
            this.changed.signalAll();
        }
        finally
        {
            this.lock.unlock();
        }
    }
}
