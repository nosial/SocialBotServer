package net.nosial.social_bot_server;

import net.nosial.socialbox.enums.StandardError;
import net.nosial.socialbox.exceptions.SocialboxException;
import net.nosial.socialbox.objects.bots.BotKey;
import net.nosial.socialbox.server.classes.ServerIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/**
 * The running bot sessions. One starts with the first request of its token and closes when it is not used for a while.
 */
final class BotSessions
{
    private static final Logger log = LoggerFactory.getLogger(BotSessions.class);
    private static final long CHECK_MILLIS = 5_000;

    private final Tokens tokens;
    private final UpdateStore store;
    private final Path directory;
    private final int maximum;
    private final long idleMillis;
    private final Map<Long, BotSession> sessions = new ConcurrentHashMap<>();
    private final Map<Long, Object> starting = new ConcurrentHashMap<>();
    private volatile boolean ended;

    /**
     * Creates the sessions, of which none runs yet.
     *
     * @param tokens The tokens.
     * @param store Where updates are kept.
     * @param directory The directory of the bots' histories and temporary files.
     * @param maximum How many sessions may run at once.
     * @param idleMillis Milliseconds without a request after which a session closes.
     */
    BotSessions(Tokens tokens, UpdateStore store, Path directory, int maximum, long idleMillis)
    {
        this.tokens = tokens;
        this.store = store;
        this.directory = directory;
        this.maximum = maximum;
        this.idleMillis = idleMillis;
    }

    /**
     * Exchanges a bot's key for a token.
     *
     * @param key The key, may be null.
     * @return The token's text.
     * @throws SocialboxException With UNAUTHORIZED if it is not the key of a bot of this server, or was revoked.
     */
    String create(BotKey key)
    {
        if(key == null || key.address() == null || key.signingKey() == null || key.kexKey() == null || !key.address().isBot() || !ServerIdentity.isLocal(key.address()))
        {
            throw new SocialboxException(StandardError.UNAUTHORIZED, "This is not the key of a bot of " + ServerIdentity.getDomain());
        }

        if(!Tokens.isActive(key))
        {
            throw new SocialboxException(StandardError.UNAUTHORIZED, "The bot's key was revoked");
        }

        String token = this.tokens.create(key);
        this.sessions.values().stream().filter(session -> session.getToken().keyHash().equals(Tokens.hash(Tokens.sessionKey(key).toString()))).forEach(session -> session.getQueue().takeOver());
        return token;
    }

    /**
     * Returns the running session of a token, entered for the caller, who leaves it afterwards.
     *
     * @param text The token's text.
     * @param remote The client's network address.
     * @return The session.
     * @throws SocialboxException With UNAUTHORIZED if the token is not valid or its key was revoked, RATE_LIMITED if
     * the network tried too many, LIMIT_EXCEEDED if no more sessions can run, SERVER_UNAVAILABLE if the server is
     * shutting down.
     */
    BotSession enter(String text, InetAddress remote)
    {
        Tokens.Token token = this.tokens.require(text, remote);
        while(true)
        {
            BotSession session = this.sessions.get(token.id());
            long now = System.currentTimeMillis();
            if(session == null || now - session.checked > CHECK_MILLIS)
            {
                if(!Tokens.isActive(token.key()))
                {
                    this.delete(token);
                    throw Tokens.unauthorized();
                }

                session = session == null ? this.start(token) : session;
                session.checked = now;
            }

            if(session.enter())
            {
                return session;
            }

            session.awaitClosed();
            this.sessions.remove(token.id(), session);
        }
    }

    /**
     * Starts the session of a token, unless it runs already.
     *
     * @param token The token.
     * @return The session.
     * @throws SocialboxException With LIMIT_EXCEEDED if no more sessions can run, SERVER_UNAVAILABLE if the server is
     * shutting down.
     */
    private BotSession start(Tokens.Token token)
    {
        synchronized(this.starting.computeIfAbsent(token.id(), id -> new Object()))
        {
            BotSession running = this.sessions.get(token.id());
            if(running != null)
            {
                return running;
            }

            if(this.ended)
            {
                throw new SocialboxException(StandardError.SERVER_UNAVAILABLE, "The server is shutting down");
            }

            this.makeRoom();
            BotSession session = new BotSession(token, this.store, this.history(token), this.directory);
            this.sessions.put(token.id(), session);
            log.info("Started the session of {}", token.key().address());
            return session;
        }
    }

    /**
     * Returns the directory of a bot's encrypted history.
     *
     * @param token The bot's token.
     * @return The directory.
     */
    private Path history(Tokens.Token token)
    {
        return this.directory.resolve(token.keyHash());
    }

    /**
     * Closes the session that was not used for longest once there are as many as allowed.
     *
     * @throws SocialboxException With LIMIT_EXCEEDED if every session is in use.
     */
    private void makeRoom()
    {
        if(this.sessions.size() < this.maximum)
        {
            return;
        }

        List<BotSession> candidates = new ArrayList<>(this.sessions.values());
        candidates.sort(Comparator.comparingLong(BotSession::idleSince));
        for(BotSession session : candidates)
        {
            if(session.closeIfIdle(System.currentTimeMillis()))
            {
                this.sessions.remove(session.getToken().id(), session);
                return;
            }
        }

        throw new SocialboxException(StandardError.LIMIT_EXCEEDED, "The server runs as many bots as it can");
    }

    /**
     * Ends a token: its session closes, and its key, updates and history are deleted.
     *
     * @param token The token.
     */
    void delete(Tokens.Token token)
    {
        synchronized(this.starting.computeIfAbsent(token.id(), id -> new Object()))
        {
            this.tokens.delete(token);
            BotSession session = this.sessions.remove(token.id());
            if(session != null)
            {
                session.close();
            }

            try
            {
                new PartialUploads(this.directory).delete(token.id());
            }
            catch(IOException e)
            {
                log.warn("The unfinished uploads of {} could not be deleted", token.key().address(), e);
            }

            Path history = this.history(token);
            if(!Files.exists(history))
            {
                return;
            }

            try(var files = Files.walk(history))
            {
                for(Path file : files.sorted(Comparator.reverseOrder()).toList())
                {
                    Files.deleteIfExists(file);
                }
            }
            catch(IOException e)
            {
                log.warn("The history of {} could not be deleted from {}", token.key().address(), history, e);
            }
        }
    }

    /**
     * Closes the sessions that were not used for a while, and deletes the unfinished uploads nobody continued.
     */
    void closeIdle()
    {
        long before = System.currentTimeMillis() - this.idleMillis;
        this.sessions.values().removeIf(session -> session.closeIfIdle(before));
        try
        {
            new PartialUploads(this.directory).sweep();
        }
        catch(IOException e)
        {
            log.warn("Unfinished uploads could not be deleted", e);
        }
    }

    /**
     * Ends every waiting poll, and keeps later ones from waiting. No session starts afterwards.
     */
    void endPolls()
    {
        this.ended = true;
        this.sessions.values().forEach(session -> session.getQueue().end());
    }

    /**
     * Closes every session, and waits until they saved their histories.
     */
    void close()
    {
        this.endPolls();
        try(var executor = Executors.newVirtualThreadPerTaskExecutor())
        {
            this.sessions.values().forEach(session -> executor.execute(session::close));
        }

        this.sessions.clear();
    }
}
