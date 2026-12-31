package net.nosial.social_bot_server;

import net.nosial.socialbox.server.classes.DatabaseConnection;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

final class DatabaseUpdateStore implements UpdateStore
{
    private static final int MAX_BATCH = 500;
    private static final int MAX_DELETED = 1_000;
    private static final long CONFIRMED_KEPT = TimeUnit.HOURS.toMillis(1);
    private static final long UNCONFIRMED_KEPT = TimeUnit.HOURS.toMillis(24);

    /**
     * A row waiting for the writer.
     *
     * @param row The values of the row, null if this only wakes the writer.
     * @param done Completes once the row is durable, null if this only wakes the writer.
     */
    private record Write(Object[] row, CompletableFuture<Void> done)
    {
    }

    private final LinkedBlockingQueue<Write> writes = new LinkedBlockingQueue<>();
    private final Map<Long, Long> confirmed = new HashMap<>();
    private final Thread writer = Thread.ofVirtual().name("social-bot-writer").start(this::write);
    private volatile boolean closed;

    @Override
    public void add(long tokenId, String key, Update update)
    {
        Write write = new Write(new Object[]{tokenId, update.id(), key, update.type(), update.payload(), System.currentTimeMillis()}, new CompletableFuture<>());
        this.writes.add(write);
        if(this.closed)
        {
            throw new IllegalStateException("The update store is closed");
        }

        try
        {
            write.done().join();
        }
        catch(CompletionException e)
        {
            throw new IllegalStateException("An update could not be stored", e.getCause());
        }
    }

    @Override
    public void confirm(long tokenId, long updateId)
    {
        synchronized(this.confirmed)
        {
            this.confirmed.merge(tokenId, updateId, Math::max);
        }

        // Only wakes the writer
        this.writes.add(new Write(null, null));
    }

    /**
     * Commits what waits, in batches, until the store is closed and nothing is left.
     */
    private void write()
    {
        while(!this.closed || !this.writes.isEmpty())
        {
            List<Write> batch = new ArrayList<>();
            try
            {
                Write first = this.writes.poll(1, TimeUnit.SECONDS);
                if(first == null)
                {
                    continue;
                }

                batch.add(first);
                this.writes.drainTo(batch, MAX_BATCH - 1);
            }
            catch(InterruptedException e)
            {
                continue;
            }

            batch.removeIf(write -> write.row() == null);
            try
            {
                this.commit(batch.stream().map(Write::row).toList());
                batch.forEach(write -> write.done().complete(null));
            }
            catch(RuntimeException e)
            {
                // One bad row must not fail the others, for example of a token that was revoked meanwhile
                batch.forEach(this::writeAlone);
            }
        }
    }

    /**
     * Commits a single row of a batch that failed.
     *
     * @param write The row.
     */
    private void writeAlone(Write write)
    {
        try
        {
            this.commit(List.<Object[]>of(write.row()));
            write.done().complete(null);
        }
        catch(RuntimeException e)
        {
            write.done().completeExceptionally(e);
        }
    }

    /**
     * Commits rows together with the confirmed positions noted so far.
     *
     * @param rows The rows, may be empty.
     */
    private void commit(List<Object[]> rows)
    {
        Map<Long, Long> positions;
        synchronized(this.confirmed)
        {
            positions = Map.copyOf(this.confirmed);
        }

        DatabaseConnection.transaction(() ->
        {
            // An event stored already is left as it is
            DatabaseConnection.batch("INSERT INTO social_bot_updates (token_id, update_id, event_key, type, payload, created) VALUES (?, ?, ?, ?, ?, ?) " +
                    "ON DUPLICATE KEY UPDATE update_id=update_id", rows);
            DatabaseConnection.batch("UPDATE social_bot_tokens SET confirmed=? WHERE id=? AND confirmed<?", positions.entrySet().stream()
                    .map(position -> new Object[]{position.getValue(), position.getKey(), position.getValue()}).toList());
        });
        synchronized(this.confirmed)
        {
            positions.forEach(this.confirmed::remove);
        }
    }

    @Override
    public List<Update> read(long tokenId, long after, int limit)
    {
        return DatabaseConnection.query("SELECT update_id, type, payload FROM social_bot_updates WHERE token_id=? AND update_id>? ORDER BY update_id LIMIT ?",
                row -> new Update(row.getLong("update_id"), row.getString("type"), row.getString("payload")), tokenId, after, limit);
    }

    @Override
    public Position position(long tokenId)
    {
        return DatabaseConnection.queryOne("SELECT confirmed, GREATEST(confirmed, COALESCE((SELECT MAX(update_id) FROM social_bot_updates WHERE token_id=t.id), 0)) AS last " +
                "FROM social_bot_tokens t WHERE id=?", row -> new Position(row.getLong("confirmed"), row.getLong("last")), tokenId);
    }

    @Override
    public Set<String> keys(long tokenId)
    {
        return new HashSet<>(DatabaseConnection.query("SELECT event_key FROM social_bot_updates WHERE token_id=?", row -> row.getString("event_key"), tokenId));
    }

    /**
     * Deletes confirmed updates after an hour, which keeps their keys until a restarted session stops offering them
     * again, and unconfirmed ones after a day.
     */
    void sweep()
    {
        long now = System.currentTimeMillis();
        // The ids of what expires count as confirmed, so they are never given out again
        DatabaseConnection.update("UPDATE social_bot_tokens t JOIN (SELECT token_id, MAX(update_id) AS expired FROM social_bot_updates WHERE created<? GROUP BY token_id) u " +
                "ON u.token_id=t.id SET t.confirmed=u.expired WHERE t.confirmed<u.expired", now - UNCONFIRMED_KEPT);
        int deleted;
        do
        {
            // Few at a time, so the writer never waits long for the locks
            deleted = DatabaseConnection.update("DELETE FROM social_bot_updates WHERE created<? AND update_id<=(SELECT confirmed FROM social_bot_tokens WHERE id=token_id) LIMIT ?",
                    now - CONFIRMED_KEPT, MAX_DELETED);
        }
        while(deleted == MAX_DELETED);
    }

    /**
     * Writes what waits and stops.
     */
    void close()
    {
        this.closed = true;
        try
        {
            this.writer.join(10_000);
        }
        catch(InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }

        this.writes.forEach(write ->
        {
            if(write.done() != null)
            {
                write.done().completeExceptionally(new IllegalStateException("The update store is closed"));
            }
        });
    }
}
