package net.nosial.social_bot_server;

import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy;
import net.nosial.socialbox.classes.encoding.Codec;
import net.nosial.socialbox.enums.Encoding;
import net.nosial.socialbox.interfaces.NamedEnumInterface;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class Json
{
    private static final Set<String> INTERNAL = Set.of("encoded", "logHead", "passes", "standing");
    private static final SnakeCaseStrategy NAMES = new SnakeCaseStrategy();

    /**
     * Encodes a value as JSON.
     *
     * @param value The value, may be null.
     * @return The JSON.
     */
    static byte[] encode(Object value)
    {
        return Codec.encode(Encoding.JSON, plain(value));
    }

    /**
     * Converts a value to maps, lists and simple values.
     *
     * @param value The value, may be null.
     * @return The converted value, null if there was none.
     */
    private static Object plain(Object value)
    {
        return switch(value)
        {
            case null -> null;
            case Map<?, ?> map ->
            {
                Map<String, Object> plain = new LinkedHashMap<>();
                map.forEach((key, item) -> put(plain, Codec.toPlain(key).toString(), item));
                yield plain;
            }
            case Collection<?> items -> items.stream().map(Json::plain).toList();
            case Record item when isObject(item) -> fields(item);
            case Enum<?> constant when !(constant instanceof NamedEnumInterface) -> constant.name().toLowerCase(Locale.ROOT);
            default -> Codec.toPlain(value);
        };
    }

    /**
     * Converts a value and adds it to a map, unless it is null.
     *
     * @param plain The map.
     * @param name The name.
     * @param value The value, may be null.
     */
    private static void put(Map<String, Object> plain, String name, Object value)
    {
        if(value != null)
        {
            plain.put(name, plain(value));
        }
    }

    /**
     * Returns whether a record is an object in JSON, and not a string such as an address.
     *
     * @param value The record.
     * @return True if it is an object.
     */
    private static boolean isObject(Record value)
    {
        return Arrays.stream(value.getClass().getDeclaredMethods()).noneMatch(method -> method.isAnnotationPresent(JsonValue.class));
    }

    /**
     * Converts the components of a record, without the internal ones.
     *
     * @param value The record.
     * @return The converted components by their names in snake case.
     */
    private static Map<String, Object> fields(Record value)
    {
        Map<String, Object> plain = new LinkedHashMap<>();
        for(RecordComponent component : value.getClass().getRecordComponents())
        {
            if(!INTERNAL.contains(component.getName()))
            {
                try
                {
                    put(plain, NAMES.translate(component.getName()), component.getAccessor().invoke(value));
                }
                catch(IllegalAccessException | InvocationTargetException e)
                {
                    throw new IllegalStateException("Cannot read " + component, e);
                }
            }
        }

        return plain;
    }
}
