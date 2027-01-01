package net.nosial.social_bot_server;

import net.nosial.socialbox.enums.TransportType;
import net.nosial.socialbox.server.SocialboxServer;
import net.nosial.socialbox.server.classes.Configuration;
import net.nosial.socialbox.server.classes.DatabaseConnection;
import net.nosial.socialbox.server.classes.PluginRegistry;
import net.nosial.socialbox.server.interfaces.PluginInterface;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class SocialBotServer implements PluginInterface
{
    public static final String NAME = "social_bot_server";
    public static final String ROOT = "bot";
    private static final Logger log = LoggerFactory.getLogger(SocialBotServer.class);
    private static final String DEFAULT_DIRECTORY = "/var/lib/socialbox/social_bot_server";
    private static final long SHUTDOWN_CHECK_MILLIS = 250;
    private static final long SWEEP_MILLIS = TimeUnit.MINUTES.toMillis(1);

    private BotSessions sessions;
    private DatabaseUpdateStore store;
    private Thread keeper;
    private volatile boolean stopped;

    @Override
    public String getName()
    {
        return NAME;
    }

    @Override
    public void load(PluginRegistry registry)
    {
        var enabled = Configuration.getTransportConfiguration().enabled();
        if(!enabled.contains(TransportType.TCP) || !enabled.contains(TransportType.HTTP))
        {
            throw new IllegalStateException("Bots are served over the http transport and signed in over tcp, so both must be enabled");
        }

        createTables();
        Path directory = Path.of(setting("directory", DEFAULT_DIRECTORY));
        try
        {
            Files.createDirectories(directory);
        }
        catch(IOException e)
        {
            throw new UncheckedIOException("Cannot create " + directory + " (plugins." + NAME + ".directory)", e);
        }

        this.store = new DatabaseUpdateStore();
        this.sessions = new BotSessions(new Tokens(), this.store, directory, number("max_sessions", 1_000), TimeUnit.MINUTES.toMillis(number("idle_minutes", 60)));
        registry.onHttp(ROOT, new BotHttpHandler(this.sessions));
        this.keeper = Thread.ofVirtual().name("social-bot-keeper").start(this::keep);
    }

    /**
     * Returns a setting of the plugin.
     *
     * @param key The setting's name below {@code plugins.social_bot_server}.
     * @param fallback The value if it is not set.
     * @return The value.
     */
    private static String setting(String key, String fallback)
    {
        Object value = Configuration.get("plugins." + NAME + "." + key);
        return value == null ? fallback : value.toString();
    }

    /**
     * Returns a numeric setting of the plugin.
     *
     * @param key The setting's name below {@code plugins.social_bot_server}.
     * @param fallback The value if it is not set.
     * @return The value, at least 1.
     * @throws IllegalArgumentException If it is not a number or below 1.
     */
    private static int number(String key, int fallback)
    {
        int value = Integer.parseInt(setting(key, Integer.toString(fallback)));
        if(value < 1)
        {
            throw new IllegalArgumentException("plugins." + NAME + "." + key + " must be at least 1");
        }

        return value;
    }

    /**
     * Creates the tables of the tokens and their updates, if they do not exist yet.
     */
    private static void createTables()
    {
        // The updates refer to the tokens
        for(String table : List.of("social_bot_tokens", "social_bot_updates"))
        {
            try(var stream = SocialBotServer.class.getResourceAsStream("/database/" + table + ".sql"))
            {
                DatabaseConnection.update(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
            catch(IOException e)
            {
                throw new UncheckedIOException("Cannot read the definition of the table " + table, e);
            }
        }
    }

    /**
     * Sweeps now and then, and ends the waiting polls as soon as the server shuts down. The server waits for its open
     * requests before it stops the plugins, so {@link #stop()} would come too late for that.
     */
    private void keep()
    {
        long nextSweep = System.currentTimeMillis() + SWEEP_MILLIS;
        while(!this.stopped)
        {
            try
            {
                Thread.sleep(SHUTDOWN_CHECK_MILLIS);
                if(SocialboxServer.EXECUTOR.isShutdown())
                {
                    this.sessions.endPolls();
                    return;
                }

                if(System.currentTimeMillis() >= nextSweep)
                {
                    nextSweep = System.currentTimeMillis() + SWEEP_MILLIS;
                    this.store.sweep();
                    this.sessions.closeIdle();
                }
            }
            catch(InterruptedException e)
            {
                return;
            }
            catch(RuntimeException e)
            {
                log.warn("The bot server could not sweep, which is tried again", e);
            }
        }
    }

    @Override
    public void stop()
    {
        this.stopped = true;
        if(this.keeper != null)
        {
            this.keeper.interrupt();
        }

        if(this.sessions != null)
        {
            this.sessions.close();
        }

        if(this.store != null)
        {
            this.store.close();
        }
    }
}
