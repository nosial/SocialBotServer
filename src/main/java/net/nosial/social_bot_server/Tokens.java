package net.nosial.social_bot_server;

import net.nosial.socialbox.classes.cryptography.Cryptography;
import net.nosial.socialbox.classes.encoding.Base64Url;
import net.nosial.socialbox.classes.encoding.Codec;
import net.nosial.socialbox.client.methods.BotsMethods;
import net.nosial.socialbox.enums.Encoding;
import net.nosial.socialbox.enums.StandardError;
import net.nosial.socialbox.exceptions.CryptographyException;
import net.nosial.socialbox.exceptions.SocialboxException;
import net.nosial.socialbox.objects.accounts.AccountSession;
import net.nosial.socialbox.objects.bots.BotKey;
import net.nosial.socialbox.objects.cryptography.TypedKey;
import net.nosial.socialbox.server.classes.DatabaseConnection;
import net.nosial.socialbox.server.classes.RateLimiter;
import net.nosial.socialbox.server.classes.ServerIdentity;
import net.nosial.socialbox.server.classes.managers.AccountLogManager;
import net.nosial.socialbox.server.classes.managers.AccountManager;
import net.nosial.socialbox.server.objects.AccountRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class Tokens
{
    private static final Logger log = LoggerFactory.getLogger(Tokens.class);
    private static final int TOKEN_BYTES = 32;
    private static final int TOKEN_LENGTH = 43;
    private static final int LOOKUPS_PER_MINUTE = 600;
    private static final int CREATIONS_PER_MINUTE = 30;

    /**
     * A token with the key it stands for.
     *
     * @param id Identifies the bot's session and its updates, and stays the same when the token is replaced.
     * @param hash The token's hash.
     * @param keyHash The hash of the key file's signing key.
     * @param key The bot's key.
     */
    record Token(long id, String hash, String keyHash, BotKey key)
    {
    }

    private final Map<String, Token> known = new ConcurrentHashMap<>();

    /**
     * Hashes a token or key.
     *
     * @param value The text.
     * @return The hash in base64url.
     */
    static String hash(String value)
    {
        return Base64Url.encode(Cryptography.hash(value.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * Returns the additional data a bot's key is sealed with, which binds it to its row.
     *
     * @param keyHash The hash of the key file's signing key.
     * @return The additional data.
     */
    private static byte[] aad(String keyHash)
    {
        return ("social_bot_server/" + keyHash).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Charges a network for creating a token.
     *
     * @param remote The client's network address.
     * @throws SocialboxException With RATE_LIMITED if it created too many.
     */
    static void throttleCreation(InetAddress remote)
    {
        RateLimiter.acquireNetwork("bot/tokens", remote, CREATIONS_PER_MINUTE, 60);
    }

    /**
     * Returns the public signing key of a key file, which names its session in the bot's account log.
     *
     * @param key The bot's key.
     * @return The public key.
     */
    static TypedKey sessionKey(BotKey key)
    {
        return BotsMethods.identity(key).signingKeyPair().publicKey();
    }

    /**
     * Returns whether a key file still opens its bot: the bot exists here and the key is an active session of it.
     *
     * @param key The bot's key.
     * @return True if it does.
     */
    static boolean isActive(BotKey key)
    {
        AccountRow account = AccountManager.getAccountByUsername(key.address().username());
        AccountSession session = account == null ? null : AccountLogManager.getState(account).getSession(sessionKey(key));
        return session != null && session.isActive();
    }

    /**
     * Stores a key under a new token, which replaces the key's earlier one.
     *
     * @param key The bot's key.
     * @return The token's text.
     */
    synchronized String create(BotKey key)
    {
        String token = Base64Url.encode(Cryptography.randomBytes(TOKEN_BYTES));
        String keyHash = hash(sessionKey(key).toString());
        String sealed = Base64Url.encode(Cryptography.seal(ServerIdentity.getInternalKey(), Codec.encode(Encoding.JSON, key), aad(keyHash)));
        DatabaseConnection.update("INSERT INTO social_bot_tokens (token_hash, key_hash, bot_key, created) VALUES (?, ?, ?, ?) " +
                "ON DUPLICATE KEY UPDATE token_hash=VALUES(token_hash), bot_key=VALUES(bot_key), created=VALUES(created)", hash(token), keyHash, sealed, System.currentTimeMillis());
        this.known.values().removeIf(other -> other.keyHash().equals(keyHash));
        return token;
    }

    /**
     * Returns the token a request names.
     *
     * @param text The token's text.
     * @param remote The client's network address.
     * @return The token.
     * @throws SocialboxException With UNAUTHORIZED if there is none, RATE_LIMITED if its network tried too many.
     */
    Token require(String text, InetAddress remote)
    {
        String hash = hash(text);
        Token token = this.known.get(hash);
        if(token != null)
        {
            return token;
        }

        RateLimiter.acquireNetwork("bot/lookups", remote, LOOKUPS_PER_MINUTE, 60);
        synchronized(this)
        {
            token = text.length() != TOKEN_LENGTH ? null : DatabaseConnection.queryOne("SELECT id, key_hash, bot_key FROM social_bot_tokens WHERE token_hash=?", row ->
            {
                String keyHash = row.getString("key_hash");
                try
                {
                    byte[] key = ServerIdentity.unseal(Base64Url.decode(row.getString("bot_key")), aad(keyHash));
                    return new Token(row.getLong("id"), hash, keyHash, Codec.decode(Encoding.JSON, key, BotKey.class));
                }
                catch(CryptographyException e)
                {
                    // Kept, since it opens again once the configuration names the host key it was sealed under
                    log.warn("The key of a bot was sealed under a host key that cryptography.previous_host_private_keys does not name");
                    return null;
                }
            }, hash);
            if(token == null)
            {
                throw unauthorized();
            }

            this.known.put(hash, token);
        }

        return token;
    }

    /**
     * Creates the error for a token that is not valid.
     *
     * @return The error, for the caller to throw.
     */
    static SocialboxException unauthorized()
    {
        return new SocialboxException(StandardError.UNAUTHORIZED, "The token is not valid");
    }

    /**
     * Deletes a token with its key and updates.
     *
     * @param token The token.
     */
    synchronized void delete(Token token)
    {
        DatabaseConnection.update("DELETE FROM social_bot_tokens WHERE id=?", token.id());
        this.known.values().removeIf(other -> other.id() == token.id());
    }
}
