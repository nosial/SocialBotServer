package net.nosial.social_bot_server;

import net.nosial.socialbox.client.SocialboxClient;
import net.nosial.socialbox.client.classes.SocialboxBot;
import net.nosial.socialbox.client.objects.BotUpdate;
import net.nosial.socialbox.objects.inbox.Message;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;

public final class BotSession
{
    private final Tokens.Token token;
    private final UpdateQueue queue;
    private final SocialboxBot bot;
    private final Path temporary;
    private final CountDownLatch gone = new CountDownLatch(1);
    private boolean closed;
    private int requests;
    private long lastRequest = System.currentTimeMillis();
    volatile long checked = System.currentTimeMillis();

    /**
     * Starts the session of a bot.
     *
     * @param token The bot's token.
     * @param store Where its updates are kept.
     * @param history The directory of its encrypted history.
     * @param temporary The directory for files that only live as long as their request.
     */
    BotSession(Tokens.Token token, UpdateStore store, Path history, Path temporary)
    {
        this.token = token;
        this.temporary = temporary;
        this.queue = new UpdateQueue(token.id(), store);
        this.bot = SocialboxBot.builder(token.key()).resolver(Loopback.resolver()).history(history).onUpdate(this::store).acceptSpaces(space -> false).build();

        try
        {
            this.bot.start();
        }
        catch(RuntimeException e)
        {
            this.bot.close();
            throw e;
        }
    }

    /**
     * Adds an update to the queue as JSON, without its empty fields.
     *
     * @param update The update.
     */
    private void store(BotUpdate update)
    {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", update.type());
        payload.put("time", update.time());
        payload.put("from", update.from());
        payload.put("chat", update.chat());
        payload.put("chat_uuid", update.chatUuid());
        payload.put("board", update.board());
        payload.put("mail", update.mail());
        payload.put("response", update.response());
        payload.put("message", update.message());
        payload.put("service", update.service());
        payload.put("item", update.item());
        payload.put("press", update.press());
        payload.put("command", update.command());
        payload.values().removeIf(Objects::isNull);
        this.queue.add(update.key(), update.type(), new String(Json.encode(payload), StandardCharsets.UTF_8));
    }

    /**
     * Returns the token the session was started with.
     *
     * @return The token.
     */
    Tokens.Token getToken()
    {
        return this.token;
    }

    /**
     * Returns the id of the session's token, which stays the same when the token is replaced.
     *
     * @return The id.
     */
    public long getTokenId()
    {
        return this.token.id();
    }

    /**
     * Returns the queue of the updates the bot received.
     *
     * @return The queue.
     */
    UpdateQueue getQueue()
    {
        return this.queue;
    }

    /**
     * Returns the running bot.
     *
     * @return The bot.
     */
    public SocialboxBot getBot()
    {
        return this.bot;
    }

    /**
     * Returns the client the bot is signed in with.
     *
     * @return The client.
     */
    public SocialboxClient getClient()
    {
        return this.bot.getClient();
    }

    /**
     * Returns the directory for files that only live as long as their request.
     *
     * @return The directory.
     */
    public Path getTemporary()
    {
        return this.temporary;
    }

    /**
     * Returns a message the bot received, which this session keeps after the server let it go.
     *
     * @param messageUuid The message.
     * @return The message, null if the bot never received it or deleted it.
     */
    public Message getReceived(UUID messageUuid)
    {
        return this.getClient().getHistory().get(SocialboxBot.RECEIVED, messageUuid.toString(), Message.class);
    }

    /**
     * Counts a request in, so the session is not closed under it.
     *
     * @return False if the session is closed.
     */
    synchronized boolean enter()
    {
        if(!this.closed)
        {
            this.requests++;
        }

        return !this.closed;
    }

    /**
     * Counts a request out, after which the session may be closed as idle.
     */
    synchronized void leave()
    {
        this.requests--;
        this.lastRequest = System.currentTimeMillis();
    }

    /**
     * Returns when the last request ended.
     *
     * @return The time in milliseconds, {@link Long#MAX_VALUE} while a request runs.
     */
    synchronized long idleSince()
    {
        return this.requests > 0 ? Long.MAX_VALUE : this.lastRequest;
    }

    /**
     * Closes the session if no request uses it.
     *
     * @param before The time in milliseconds up to which the last request must have ended.
     * @return True if this call closed it.
     */
    boolean closeIfIdle(long before)
    {
        synchronized(this)
        {
            if(this.closed || this.idleSince() > before)
            {
                return false;
            }

            this.closed = true;
        }

        this.closeBot();
        return true;
    }

    /**
     * Ends the waiting polls, closes the session even if requests use it, and waits until it is closed.
     */
    void close()
    {
        boolean closing = false;
        synchronized(this)
        {
            if(!this.closed)
            {
                this.closed = true;
                closing = true;
            }
        }

        this.queue.end();
        if(closing)
        {
            this.closeBot();
        }

        this.awaitClosed();
    }

    /**
     * Closes the bot, and lets go whoever waits for that.
     */
    private void closeBot()
    {
        try
        {
            this.bot.close();
        }
        finally
        {
            this.gone.countDown();
        }
    }

    /**
     * Waits until a closing session let go of its history, which the next one opens.
     */
    void awaitClosed()
    {
        try
        {
            this.gone.await();
        }
        catch(InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
    }
}
