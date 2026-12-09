// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Copies acyclic JSON-like values into immutable trees without narrowing numbers. */
public final class TargetValues {
    private TargetValues() {}

    @SuppressWarnings("unchecked")
    public static <V> Map<String, V> copyMap(Map<String, V> input) {
        if (input == null) throw new IllegalArgumentException("Map must not be null");
        return (Map<String, V>) freeze(input);
    }

    public static <V> Map<String, V> put(Map<String, V> prior, String key, V input) {
        if (key == null) throw new IllegalArgumentException("Map key must be a String, got null");
        Map<String, V> copy = new LinkedHashMap<>(prior);
        copy.put(key, input);
        return copyMap(copy);
    }

    /** Validate before Groovy can narrow a Number into an int/long slot. */
    public static BigInteger integer(Number input, String path) {
        if (input instanceof BigInteger value) return value;
        if (input instanceof Byte || input instanceof Short || input instanceof Integer || input instanceof Long)
            return BigInteger.valueOf(input.longValue());
        throw new IllegalArgumentException(path + ": expected integral JVM number, got " + input.getClass().getSimpleName());
    }

    public static Integer int32(Number input, String path) {
        try { return integer(input, path).intValueExact(); }
        catch (ArithmeticException ex) { throw new IllegalArgumentException(path + ": integer outside int32 range", ex); }
    }

    public static Long int64(Number input, String path) {
        try { return integer(input, path).longValueExact(); }
        catch (ArithmeticException ex) { throw new IllegalArgumentException(path + ": integer outside int64 range", ex); }
    }

    // Stored collection subtrees are immutable scalar values to ordinary Klum copyFrom.
    // Public logical getters and the wire boundary unwrap them back to JSON Maps/Lists.
    private record JsonTree(Object value) {}

    @SuppressWarnings("unchecked")
    public static <V> Map<String, V> storeMap(Map<String, V> input) {
        Map<String, V> values = copyMap(input);
        Map<String, V> stored = new LinkedHashMap<>();
        values.forEach((key, value) -> stored.put(key,
            (V) (value instanceof Map<?, ?> || value instanceof List<?> ? new JsonTree(value) : value)));
        return stored; // Klum owns this detached outer map and exposes a read-only model getter.
    }

    public static <V> Map<String, V> putStored(Map<String, V> prior, String key, V input) {
        if (key == null) throw new IllegalArgumentException("Map key must be a String, got null");
        Map<String, V> copy = new LinkedHashMap<>(prior);
        copy.put(key, input);
        return storeMap(copy);
    }

    public static Object freeze(Object input) {
        return freeze(input, "");
    }

    public static Object freeze(Object input, String path) {
        return freeze(input, path, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    /** The identity set tracks only the active path, so shared acyclic subtrees are allowed. */
    public static Object freeze(Object input, String path, Set<Object> visiting) {
        if (input instanceof JsonTree tree) return tree.value;

        if (input instanceof groovy.lang.GString text) return text.toString();
        if (input == null || input instanceof String || input instanceof Boolean) return input;
        if (input instanceof Number) {
            if ((input instanceof Double value && !Double.isFinite(value))
                    || (input instanceof Float floatValue && !Float.isFinite(floatValue)))
                throw new IllegalArgumentException(path + ": non-finite number");
            if (!(input instanceof Byte || input instanceof Short || input instanceof Integer
                    || input instanceof Long || input instanceof BigInteger || input instanceof BigDecimal
                    || input instanceof Float || input instanceof Double))
                throw new IllegalArgumentException(path + ": unsupported number type " + input.getClass().getName());
            return input;
        }
        if (!(input instanceof Map<?, ?> || input instanceof List<?>))
            throw new IllegalArgumentException(path + ": not a JSON value tree: " + input.getClass().getName());
        if (!visiting.add(input)) throw new IllegalArgumentException(path + ": cyclic value tree");
        try {
            if (input instanceof Map<?, ?> map) {
                Map<String, Object> result = new LinkedHashMap<>();
                for (var entry : map.entrySet()) {
                    Object rawKey = entry.getKey() instanceof groovy.lang.GString text ? text.toString() : entry.getKey();
                    if (!(rawKey instanceof String key))
                        throw new IllegalArgumentException(path + ": non-String Map key");
                    if (result.containsKey(key))
                        throw new IllegalArgumentException(pointer(path, key) + ": duplicate Map key after String conversion");
                    result.put(key, freeze(entry.getValue(), pointer(path, key), visiting));
                }
                return Collections.unmodifiableMap(result);
            }
            List<?> list = (List<?>) input;
            List<Object> result = new ArrayList<>(list.size());
            for (int i = 0; i < list.size(); i++)
                result.add(freeze(list.get(i), pointer(path, i), visiting));
            return Collections.unmodifiableList(result);
        } finally {
            visiting.remove(input);
        }
    }

    public static String pointer(String parent, Object token) {
        return parent + "/" + token.toString().replace("~", "~0").replace("/", "~1");
    }
}
