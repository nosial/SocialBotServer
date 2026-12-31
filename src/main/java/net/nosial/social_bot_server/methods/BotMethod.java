package net.nosial.social_bot_server.methods;

import net.nosial.social_bot_server.BotSession;
import net.nosial.social_bot_server.Parameters;
import net.nosial.social_bot_server.ApiMethod;
import net.nosial.socialbox.client.SocialboxClient;
import net.nosial.socialbox.server.objects.PluginHttpRequest;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandleProxies;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

@FunctionalInterface
public interface BotMethod
{
    /**
     * Calls the method.
     *
     * @param call The call.
     * @return The result, encoded as JSON, or a {@code PluginHttpResponse} that is sent as it is.
     * @throws Exception If the call fails.
     */
    Object call(Call call) throws Exception;

    /**
     * Adds the static methods of a class that are annotated with {@link ApiMethod}.
     *
     * @param methods The methods by name, to which these are added.
     * @param type The class.
     * @throws IllegalStateException If a name is taken or a method cannot be called.
     */
    static void register(Map<String, BotMethod> methods, Class<?> type)
    {
        register(methods, "", type, null);
    }

    /**
     * Adds the methods of an object that are annotated with {@link ApiMethod}.
     *
     * @param methods The methods by name, to which these are added.
     * @param prefix What their names start with.
     * @param instance The object.
     * @throws IllegalStateException If a name is taken or a method cannot be called.
     */
    static void register(Map<String, BotMethod> methods, String prefix, Object instance)
    {
        register(methods, prefix, instance.getClass(), instance);
    }

    /**
     * Adds the annotated methods of a class.
     *
     * @param methods The methods by name, to which these are added.
     * @param prefix What their names start with.
     * @param type The class.
     * @param instance What they are called on, null if they are static.
     * @throws IllegalStateException If a name is taken or a method cannot be called.
     */
    private static void register(Map<String, BotMethod> methods, String prefix, Class<?> type, Object instance)
    {
        for(Method method : type.getDeclaredMethods())
        {
            ApiMethod declaration = method.getAnnotation(ApiMethod.class);
            if(declaration == null)
            {
                continue;
            }

            if(!List.of(method.getParameterTypes()).equals(List.of(Call.class)))
            {
                throw new IllegalStateException(method + " does not take a call");
            }

            try
            {
                method.setAccessible(true);
                MethodHandle handle = MethodHandles.lookup().unreflect(method);
                BotMethod callable = MethodHandleProxies.asInterfaceInstance(BotMethod.class, instance == null ? handle : handle.bindTo(instance));
                if(methods.putIfAbsent(prefix + declaration.value(), callable) != null)
                {
                    throw new IllegalStateException("There are two methods " + prefix + declaration.value());
                }
            }
            catch(ReflectiveOperationException | RuntimeException e)
            {
                throw new IllegalStateException("Cannot register " + method, e);
            }
        }
    }

    /**
     * A call of a method.
     *
     * @param session The bot's session.
     * @param parameters The parameters.
     * @param request The HTTP request.
     */
    record Call(BotSession session, Parameters parameters, PluginHttpRequest request)
    {
        /**
         * Returns the client of the bot's session.
         *
         * @return The client.
         */
        SocialboxClient client()
        {
            return this.session.getClient();
        }
    }
}
