package net.nosial.social_bot_server;

import com.fasterxml.jackson.core.type.TypeReference;
import net.nosial.socialbox.classes.encoding.Codec;
import net.nosial.socialbox.enums.Encoding;
import net.nosial.socialbox.enums.StandardError;
import net.nosial.socialbox.exceptions.SocialboxException;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public final class Parameters
{
    private final Map<String, Object> values;

    /**
     * Creates the parameters.
     *
     * @param values The values by name.
     */
    public Parameters(Map<String, Object> values)
    {
        this.values = values;
    }

    /**
     * Reads the parameters of a request.
     *
     * @param query The query string, may be empty.
     * @param json The JSON body, null or empty if there is none.
     * @return The parameters.
     * @throws SocialboxException With BAD_REQUEST if either is malformed.
     */
    static Parameters parse(String query, byte[] json)
    {
        Map<String, Object> values = new HashMap<>();
        try
        {
            for(String pair : query.split("&"))
            {
                int equals = pair.indexOf('=');
                if(equals > 0)
                {
                    values.put(URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8), URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
                }
            }

            if(json != null && json.length > 0)
            {
                values.putAll(Codec.decode(Encoding.JSON, json, new TypeReference<Map<String, Object>>() {}));
            }
        }
        catch(RuntimeException e)
        {
            throw new SocialboxException(StandardError.BAD_REQUEST, "Parameters are a JSON object or a query string", e);
        }

        return new Parameters(values);
    }

    /**
     * Returns a parameter.
     *
     * @param name The name.
     * @param type The type to convert it to.
     * @param <T> The type.
     * @return The value, null if it is missing.
     * @throws SocialboxException With BAD_REQUEST if it is malformed.
     */
    public <T> T get(String name, Class<T> type)
    {
        return this.convert(name, () -> Codec.convert(this.values.get(name), type));
    }

    /**
     * Returns a parameter, or a fallback if it is missing.
     *
     * @param name The name.
     * @param type The type to convert it to.
     * @param fallback The value if it is missing.
     * @param <T> The type.
     * @return The value.
     * @throws SocialboxException With BAD_REQUEST if it is malformed.
     */
    public <T> T get(String name, Class<T> type, T fallback)
    {
        T value = this.get(name, type);
        return value == null ? fallback : value;
    }

    /**
     * Returns a parameter that must be there.
     *
     * @param name The name.
     * @param type The type to convert it to.
     * @param <T> The type.
     * @return The value.
     * @throws SocialboxException With BAD_REQUEST if it is missing or malformed.
     */
    public <T> T require(String name, Class<T> type)
    {
        T value = this.get(name, type);
        if(value == null)
        {
            throw new SocialboxException(StandardError.BAD_REQUEST, "The parameter " + name + " is missing");
        }

        return value;
    }

    /**
     * Returns a list. A single value counts as a list of one.
     *
     * @param name The name.
     * @param type The type to convert the items to.
     * @param <T> The item type.
     * @return The items, empty if the parameter is missing.
     * @throws SocialboxException With BAD_REQUEST if an item is malformed.
     */
    public <T> List<T> list(String name, Class<T> type)
    {
        Object value = this.values.get(name);
        if(value == null)
        {
            return List.of();
        }

        List<?> items = value instanceof List<?> list ? list : List.of(value);
        return this.convert(name, () -> items.stream().map(item -> (T) Objects.requireNonNull(Codec.convert(item, type))).toList());
    }

    /**
     * Returns whether a parameter is there and not null.
     *
     * @param name The name.
     * @return True if it is.
     */
    public boolean has(String name)
    {
        return this.values.get(name) != null;
    }

    /**
     * Runs the conversion of a parameter.
     *
     * @param name The name.
     * @param conversion Converts the value, and only runs if there is one.
     * @param <T> The result type.
     * @return The converted value, null if the parameter is missing.
     * @throws SocialboxException With BAD_REQUEST if the conversion fails.
     */
    private <T> T convert(String name, Supplier<T> conversion)
    {
        try
        {
            return this.values.get(name) == null ? null : conversion.get();
        }
        catch(RuntimeException e)
        {
            throw new SocialboxException(StandardError.BAD_REQUEST, "The parameter " + name + " is malformed", e);
        }
    }
}
