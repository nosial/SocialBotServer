package net.nosial.social_bot_server;

import net.nosial.social_bot_server.methods.AccountMethods;
import net.nosial.social_bot_server.methods.BoardMethods;
import net.nosial.social_bot_server.methods.BotMethod;
import net.nosial.social_bot_server.methods.ChatMethods;
import net.nosial.social_bot_server.methods.FileMethods;
import net.nosial.social_bot_server.methods.InboxMethods;
import net.nosial.social_bot_server.methods.SpaceMethods;
import net.nosial.socialbox.Protocol;
import net.nosial.socialbox.client.SocialboxClient;
import net.nosial.socialbox.client.methods.BotsMethods;
import net.nosial.socialbox.enums.StandardError;
import net.nosial.socialbox.exceptions.CryptographyException;
import net.nosial.socialbox.exceptions.SocialboxException;
import net.nosial.socialbox.exceptions.VerificationException;
import net.nosial.socialbox.objects.addresses.BoardAddress;
import net.nosial.socialbox.objects.addresses.ChatAddress;
import net.nosial.socialbox.objects.bots.BotKey;
import net.nosial.socialbox.server.interfaces.PluginHttpHandlerInterface;
import net.nosial.socialbox.server.objects.PluginHttpRequest;
import net.nosial.socialbox.server.objects.PluginHttpResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class BotHttpHandler implements PluginHttpHandlerInterface
{
    private static final Logger log = LoggerFactory.getLogger(BotHttpHandler.class);
    private static final int MAX_LIMIT = 100;
    private static final long MAX_WAIT_SECONDS = 50;

    private final BotSessions sessions;
    private final Map<String, BotMethod> methods;

    /**
     * Creates the handler with every method of the API.
     *
     * @param sessions The running bot sessions.
     */
    BotHttpHandler(BotSessions sessions)
    {
        this.sessions = sessions;
        Map<String, BotMethod> all = new HashMap<>();
        for(Class<?> type : List.of(AccountMethods.class, InboxMethods.class, ChatMethods.class, BoardMethods.class, FileMethods.class, BotHttpHandler.class))
        {
            BotMethod.register(all, type);
        }

        BotMethod.register(all, "chats", new SpaceMethods<>("chat", ChatAddress.class, SocialboxClient::chats));
        BotMethod.register(all, "boards", new SpaceMethods<>("board", BoardAddress.class, SocialboxClient::boards));
        this.methods = Map.copyOf(all);
    }

    /**
     * Returns the names of the methods that run in a session.
     *
     * @return The names.
     */
    Set<String> getMethodNames()
    {
        return this.methods.keySet();
    }

    @Override
    public PluginHttpResponse handle(PluginHttpRequest request)
    {
        String method = null;
        try
        {
            String[] path = request.path().substring(1).split("/", -1);
            method = path[path.length - 1];
            if(path.length == 1 && method.equals("tokensCreate") && request.method().equals("POST"))
            {
                return ok(Json.encode(this.create(request)));
            }

            if(path.length != 2)
            {
                throw new SocialboxException(StandardError.NOT_FOUND, "Methods are called at /bot/<token>/<method>");
            }

            return this.call(path[0], method, request);
        }
        catch(SocialboxException e)
        {
            if(e.is(StandardError.INTERNAL_SERVER_ERROR))
            {
                return unexpected(method, e);
            }

            return error(e.getError(), e.getMessage(), e.getData(), e.getRetryAfter());
        }
        catch(CryptographyException | VerificationException e)
        {
            return error(StandardError.CRYPTOGRAPHIC_ERROR, e.getMessage(), null, null);
        }
        catch(IllegalArgumentException e)
        {
            return error(StandardError.BAD_REQUEST, e.getMessage(), null, null);
        }
        catch(Exception e)
        {
            return unexpected(method, e);
        }
    }

    /**
     * Logs a failure that is not the caller's fault, and answers without its details.
     *
     * @param method The method, null if the path was not read yet.
     * @param failure The failure.
     * @return The response.
     */
    private static PluginHttpResponse unexpected(String method, Exception failure)
    {
        // The method only, since the path holds the token
        log.error("The bot method {} failed", method, failure);
        return error(StandardError.INTERNAL_SERVER_ERROR, "Internal server error", null, null);
    }

    /**
     * Answers {@code tokensCreate}, which exchanges a bot's key or key file for a token.
     *
     * @param request The HTTP request.
     * @return The token and the bot's address.
     * @throws SocialboxException With UNAUTHORIZED if the key opens no bot of this server, BAD_REQUEST if it is missing
     * or malformed, RATE_LIMITED if the network created too many tokens.
     */
    private Object create(PluginHttpRequest request)
    {
        Tokens.throttleCreation(request.remote());
        Parameters parameters = Parameters.parse("", request.body());
        BotKey key;
        if(parameters.has("key_file"))
        {
            key = BotsMethods.load(parameters.require("key_file", byte[].class), parameters.get("passphrase", String.class));
        }
        else
        {
            key = parameters.require("key", BotKey.class);
        }

        String token = this.sessions.create(key);
        this.sessions.enter(token, request.remote()).leave();
        return Map.of("token", token, "address", key.address());
    }

    /**
     * Calls a method in the session of a token.
     *
     * @param token The token's text.
     * @param name The method.
     * @param request The HTTP request.
     * @return The response.
     * @throws SocialboxException With UNAUTHORIZED if the token is not valid, RPC_METHOD_NOT_FOUND if there is no such
     * method.
     * @throws Exception If the method fails.
     */
    private PluginHttpResponse call(String token, String name, PluginHttpRequest request) throws Exception
    {
        BotSession session = this.sessions.enter(token, request.remote());
        try
        {
            if(name.equals("tokensRevoke"))
            {
                Tokens.Token revoked = session.getToken();
                this.sessions.delete(revoked);
                return ok("true".getBytes(StandardCharsets.UTF_8));
            }

            BotMethod method = this.methods.get(name);
            if(method == null)
            {
                throw new SocialboxException(StandardError.RPC_METHOD_NOT_FOUND, "There is no method " + name);
            }

            Parameters parameters = Parameters.parse(request.query(), FileMethods.takesBody(name) ? null : request.body());
            Object result = method.call(new BotMethod.Call(session, parameters, request));
            return switch(result)
            {
                case PluginHttpResponse response -> response;
                case UpdateQueue.Page page -> ok(encode(page));
                case null -> ok("null".getBytes(StandardCharsets.UTF_8));
                default -> ok(Json.encode(result));
            };
        }
        finally
        {
            session.leave();
        }
    }

    /**
     * Answers {@code updatesPoll} with the next updates of the session's queue.
     *
     * @param call The call.
     * @return The page.
     * @throws InterruptedException If interrupted while waiting.
     */
    @ApiMethod("updatesPoll")
    private static Object poll(BotMethod.Call call) throws InterruptedException
    {
        Parameters parameters = call.parameters();
        int limit = Math.clamp(parameters.get("limit", Integer.class, MAX_LIMIT), 1, MAX_LIMIT);
        long wait = Math.clamp(parameters.get("wait", Long.class, 0L), 0, MAX_WAIT_SECONDS);
        return call.session().getQueue().poll(parameters.get("after", Long.class), limit, wait * 1000, Set.copyOf(parameters.list("types", String.class)));
    }

    /**
     * Writes a page. The stored updates are JSON already, so they only get their ids.
     *
     * @param page The page.
     * @return The page as JSON.
     */
    static byte[] encode(UpdateQueue.Page page)
    {
        StringBuilder json = new StringBuilder("{\"items\":[");
        for(UpdateStore.Update update : page.items())
        {
            json.append(json.charAt(json.length() - 1) == '[' ? "" : ",").append("{\"id\":").append(update.id()).append(',').append(update.payload(), 1, update.payload().length());
        }

        return json.append("],\"cursor\":").append(page.cursor()).append(",\"more\":").append(page.more()).append('}').toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Wraps a result in a successful response.
     *
     * @param result The result as JSON.
     * @return The response.
     */
    private static PluginHttpResponse ok(byte[] result)
    {
        byte[] start = "{\"ok\":true,\"result\":".getBytes(StandardCharsets.UTF_8);
        byte[] body = new byte[start.length + result.length + 1];
        System.arraycopy(start, 0, body, 0, start.length);
        System.arraycopy(result, 0, body, start.length, result.length);
        body[body.length - 1] = '}';
        return new PluginHttpResponse(200, Protocol.CONTENT_TYPE_JSON, body, Map.of("Cache-Control", "no-store"));
    }

    /**
     * Makes the response of a failed call.
     *
     * @param error The error.
     * @param message What went wrong.
     * @param data More about the error, null if there is nothing.
     * @param retryAfter Seconds after which to try again, null if unknown.
     * @return The response.
     */
    static PluginHttpResponse error(StandardError error, String message, Object data, Long retryAfter)
    {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("code", error.getCode());
        details.put("name", error.name());
        details.put("message", message);
        details.put("data", data);
        Map<String, String> headers = new HashMap<>(Map.of("Cache-Control", "no-store"));
        if(retryAfter != null)
        {
            headers.put("Retry-After", Long.toString(Math.max(1, retryAfter)));
        }

        return new PluginHttpResponse(status(error), Protocol.CONTENT_TYPE_JSON, Json.encode(Map.of("ok", false, "error", details)), headers);
    }

    /**
     * Returns the HTTP status an error is answered with.
     *
     * @param error The error.
     * @return The status.
     */
    private static int status(StandardError error)
    {
        return switch(error)
        {
            case UNAUTHORIZED -> 401;
            case BOT_REFUSED -> 403;
            case RPC_METHOD_NOT_FOUND, PEER_NOT_FOUND, RECIPIENT_NOT_FOUND -> 404;
            default -> error.isTransport() ? 503 : error.getDataPlaneStatus();
        };
    }
}
