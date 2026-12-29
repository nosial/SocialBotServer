package net.nosial.social_bot_server;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ApiMethod
{
    /**
     * The method's name in the API, such as {@code chatsSend}. In {@code SpaceMethods} it is what follows {@code chats}
     * or {@code boards}.
     *
     * @return The name.
     */
    String value();
}
