// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets;

import com.blackbuild.klum.ast.Struct;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Presence-aware serialization of generated selected targets, using their public getters. */
public final class TargetWire {
    private TargetWire() {}

    public static List<Field> fields(Class<?> type) {
        List<Field> result = Arrays.stream(type.getDeclaredFields())
                .filter(field -> field.isAnnotationPresent(TargetField.class))
                .sorted(Comparator.comparing(field -> field.getAnnotation(TargetField.class).name()))
                .toList();
        if (result.isEmpty())
            throw new IllegalArgumentException(type.getName() + ": not a generated selected target");
        return result;
    }

    public static PresenceState presence(Object target, String external) {
        Objects.requireNonNull(target, "target");
        for (Field field : fields(target.getClass())) {
            TargetField meta = field.getAnnotation(TargetField.class);
            if (meta.name().equals(external)) return state(target, meta, meta.schemaPath());
        }
        throw new IllegalArgumentException("Unknown selected field " + external);
    }

    public static Map<String, Object> document(Object target) { return document(target, ""); }

    public static Map<String, Object> document(Object target, String path) {
        if (target == null) throw new IllegalArgumentException(path + ": target must not be null");
        Map<String, Object> result = new LinkedHashMap<>();
        for (Field field : fields(target.getClass())) {
            TargetField meta = field.getAnnotation(TargetField.class);
            String location = TargetValues.pointer(path, meta.name());
            switch (state(target, meta, location)) {
                case ABSENT -> {
                    if (meta.required()) throw failure(location, meta, "required field is absent");
                }
                case NULL -> {
                    if (!meta.nullable()) throw failure(location, meta, "field is not nullable");
                    result.put(meta.name(), null);
                }
                case VALUE -> {
                    Object value = getter(target, field.getName(), location);
                    if (value == null) throw failure(location, meta, "VALUE state has no payload");
                    Object wire = switch (meta.shape()) {
                        case OBJECT -> document(requireType(meta.valueType(), value, location), location);
                        case OBJECT_LIST, SCALAR_LIST -> list(meta, value, location);
                        case MAP -> map(meta, value, location);
                        case SCALAR -> scalar(meta.valueType(), value, location);
                    };
                    result.put(meta.name(), wire);
                }
            }
        }
        TargetResource resource = target.getClass().getAnnotation(TargetResource.class);
        if (resource != null && (!resource.apiVersion().equals(result.get("apiVersion"))
                || !resource.kind().equals(result.get("kind"))))
            throw new IllegalArgumentException(path + ": expected GVK " + resource.apiVersion() + "/"
                    + resource.kind() + ", got " + result.get("apiVersion") + "/" + result.get("kind"));
        return Collections.unmodifiableMap(result);
    }

    private static List<Object> list(TargetField meta, Object group, String path) {
        Object elements = getter(group, "elements", path);
        if (!(elements instanceof List<?> values))
            throw failure(path, meta, "list group has no List elements");
        List<Object> result = new ArrayList<>(values.size());
        for (int i = 0; i < values.size(); i++) {
            String location = TargetValues.pointer(path, i);
            Object value = values.get(i);
            result.add(meta.shape() == FieldShape.OBJECT_LIST
                    ? document(requireType(meta.valueType(), value, location), location)
                    : scalar(meta.valueType(), value, location));
        }
        return Collections.unmodifiableList(result);
    }

    private static Map<String, Object> map(TargetField meta, Object value, String path) {
        if (!(value instanceof Map<?, ?> values)) throw failure(path, meta, "expected Map");
        Map<String, Object> result = new LinkedHashMap<>();
        for (var entry : values.entrySet()) {
            if (!(entry.getKey() instanceof String key)) throw failure(path, meta, "non-String Map key");
            result.put(key, scalar(meta.valueType(), entry.getValue(), TargetValues.pointer(path, key)));
        }
        return Collections.unmodifiableMap(result);
    }

    public static Object scalar(Class<?> type, Object value, String path) {
        if (type == Object.class) return TargetValues.freeze(value, path);
        requireType(type, value, path);
        if (value instanceof IntOrString scalar) return scalar.value();
        if (value instanceof Enum<?> token) {
            try {
                Struct.Name name = type.getField(token.name()).getAnnotation(Struct.Name.class);
                return name == null ? token.name() : name.value();
            } catch (NoSuchFieldException exception) {
                throw new IllegalArgumentException(path + ": invalid generated enum descriptor", exception);
            }
        }
        return TargetValues.freeze(value, path);
    }

    private static Object requireType(Class<?> type, Object value, String path) {
        if (value == null) throw new IllegalArgumentException(path + ": null collection/object value is not allowed");
        if (!type.isInstance(value)) throw new IllegalArgumentException(path + ": expected " + type.getSimpleName()
                + ", got " + value.getClass().getSimpleName());
        return value;
    }

    private static PresenceState state(Object target, TargetField meta, String path) {
        Object value = getter(target, meta.presence(), path);
        if (!(value instanceof PresenceState state)) throw failure(path, meta, "missing/invalid presence state");
        return state;
    }

    private static Object getter(Object target, String property, String path) {
        String name = "get" + Character.toUpperCase(property.charAt(0)) + property.substring(1);
        try {
            return target.getClass().getMethod(name).invoke(target);
        } catch (InvocationTargetException exception) {
            throw new IllegalArgumentException(path + ": generated getter " + name + " failed", exception.getCause());
        } catch (ReflectiveOperationException exception) {
            throw new IllegalArgumentException(path + ": missing public generated getter " + name, exception);
        }
    }

    private static IllegalArgumentException failure(String path, TargetField meta, String message) {
        return new IllegalArgumentException(path + ": " + message + " (" + meta.schemaPath() + ")");
    }
}
