package net.nosial.social_bot_server;

import java.util.List;
import java.util.Set;

interface UpdateStore
{
    /**
     * Stores an update. Returns once it is durable.
     *
     * @param tokenId The bot's token.
     * @param key Identifies the event. One that is stored already is left as it is.
     * @param update The update.
     * @throws IllegalStateException If it could not be stored.
     */
    void add(long tokenId, String key, Update update);

    /**
     * Returns updates after an id, oldest first.
     *
     * @param tokenId The bot's token.
     * @param after The id.
     * @param limit The most updates.
     * @return The updates, empty if there are none.
     */
    List<Update> read(long tokenId, long after, int limit);

    /**
     * Notes that a bot has every update up to an id. It becomes durable shortly after.
     *
     * @param tokenId The bot's token.
     * @param updateId The id.
     */
    void confirm(long tokenId, long updateId);

    /**
     * Returns where a bot's queue stands.
     *
     * @param tokenId The bot's token.
     * @return The position.
     */
    Position position(long tokenId);

    /**
     * Returns the event keys of the stored updates.
     *
     * @param tokenId The bot's token.
     * @return The keys.
     */
    Set<String> keys(long tokenId);

    /**
     * A stored update.
     *
     * @param id Its id, which rises within a bot's queue.
     * @param type The type.
     * @param payload Everything else, as a JSON object with at least one member.
     */
    record Update(long id, String type, String payload)
    {
    }

    /**
     * Where a bot's queue stands.
     *
     * @param confirmed The last update the bot confirmed.
     * @param last The last id given out.
     */
    record Position(long confirmed, long last)
    {
    }
}
