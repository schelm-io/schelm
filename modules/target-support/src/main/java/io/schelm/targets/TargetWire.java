// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets;

import com.blackbuild.klum.ast.Struct;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Presence-aware serialization of generated selected targets, using their public getters. */
public final class TargetWire {
    private TargetWire() {}

    /** Validates a selected root's wire declaration without materializing its payload. */
    public static TargetResource requireResource(Class<?> type) {
        TargetResource resource = resourceDeclaration(type, true);
        fields(type, true);
        return resource;
    }

    private static TargetResource resourceDeclaration(Class<?> type, boolean required) {
        TargetResource resource = type.getDeclaredAnnotation(TargetResource.class);
        if (resource == null && required) throw missingResource(type);
        if (resource != null) {
            if (!resource.apiVersion().matches("(?:[a-z0-9.-]+/)?[A-Za-z0-9]+") || resource.kind().isBlank())
                throw new IllegalArgumentException("Invalid TargetResource GVK metadata: " + type.getName());
            if (!resource.schemaSha256().matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Invalid TargetResource schemaSha256: " + type.getName());
        }
        for (Class<?> parent = type.getSuperclass(); parent != null; parent = parent.getSuperclass()) {
            TargetResource ancestor = parent.getDeclaredAnnotation(TargetResource.class);
            if (ancestor == null) continue;
            if (resource == null) throw missingResource(type);
            if (!resource.apiVersion().equals(ancestor.apiVersion()) || !resource.kind().equals(ancestor.kind()))
                throw ancestryConflict(type, parent, "GVK");
            if (resource.scope() != ancestor.scope())
                throw ancestryConflict(type, parent, "scope");
            // Stage 1 specializations keep the same original file provenance.
            if (!resource.schemaSha256().equals(ancestor.schemaSha256()))
                throw ancestryConflict(type, parent, "schemaSha256");
        }
        return resource;
    }

    private static IllegalArgumentException missingResource(Class<?> type) {
        return new IllegalArgumentException(type.getName() + ": typed root must directly declare @TargetResource");
    }

    private static IllegalArgumentException ancestryConflict(Class<?> type, Class<?> ancestor, String attribute) {
        return new IllegalArgumentException(type.getName() + ": TargetResource " + attribute
                + " differs from annotated ancestor " + ancestor.getName());
    }

    /**
     * Selects annotated slots on the class and its superclasses, ordered by wire name.
     * Each wire name has one declaration. A selected Java field cannot be hidden
     * by another declaration, including one without a descriptor.
     */
    public static List<Field> fields(Class<?> type) {
        return fields(type, type.isAnnotationPresent(TargetResource.class));
    }

    private static List<Field> fields(Class<?> type, boolean resource) {
        Map<String, Field> byJavaName = new HashMap<>();
        Map<String, Field> byWireName = new TreeMap<>();
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            Field[] declared = current.getDeclaredFields();
            Arrays.sort(declared, Comparator.comparing(Field::getName));
            for (Field field : declared) {
                TargetField meta = field.getAnnotation(TargetField.class);
                Field sameSlot = byJavaName.putIfAbsent(field.getName(), field);
                if (sameSlot != null && (meta != null || sameSlot.isAnnotationPresent(TargetField.class)))
                    throw fieldConflict(type, "shadowed target field", sameSlot, field);
                if (meta == null) continue;
                if (resource && ("apiVersion".equals(meta.name()) || "kind".equals(meta.name())))
                    throw new IllegalArgumentException(type.getName() + ": reserved wire name '" + meta.name()
                            + "' (" + field + ")");
                Field sameWireName = byWireName.putIfAbsent(meta.name(), field);
                if (sameWireName != null)
                    throw fieldConflict(type, "duplicate wire name '" + meta.name() + "'", sameWireName, field);
            }
        }
        if (byWireName.isEmpty() && !resource)
            throw new IllegalArgumentException(type.getName() + ": not a generated selected target");
        return List.copyOf(byWireName.values());
    }

    private static IllegalArgumentException fieldConflict(Class<?> type, String problem, Field first, Field second) {
        return new IllegalArgumentException(type.getName() + ": " + problem + " (" + first + ", " + second + ")");
    }

    public static PresenceState presence(Object target, String external) {
        Objects.requireNonNull(target, "target");
        for (Field field : fields(target.getClass())) {
            TargetField meta = field.getAnnotation(TargetField.class);
            if (meta.name().equals(external)) return state(target, meta, meta.schemaPath());
        }
        throw new IllegalArgumentException("Unknown selected field " + external);
    }

    /** Projects a detached document from the root with an empty JSON Pointer. */
    public static Map<String, Object> document(Object target) { return document(target, ""); }

    /**
     * Projects a detached document starting at the supplied JSON Pointer.
     * Child entry selection runs under a declared resource root. A document
     * rooted at an unannotated payload preserves authored entries throughout.
     */
    public static Map<String, Object> document(Object target, String path) {
        return document(target, path, false);
    }

    /** Projects a concrete resource root. Payload-only types can be projected via document. */
    public static Map<String, Object> resourceDocument(Object target) {
        return document(target, "", true);
    }

    private static Map<String, Object> document(Object target, String path, boolean requireResource) {
        if (target == null) throw new IllegalArgumentException(path + ": target must not be null");
        TargetResource resource = resourceDeclaration(target.getClass(), requireResource);
        return project(target, path, resource, fields(target.getClass(), resource != null), resource != null);
    }

    private static Map<String, Object> childDocument(Object child, String path, boolean selectChildren) {
        TargetResource resource = resourceDeclaration(child.getClass(), false);
        List<Field> fields = fields(child.getClass(), resource != null);
        Map<String, Object> projected = project(child, path, resource, fields, selectChildren);
        if (selectChildren && resource == null && child instanceof TargetWireProjection selector) {
            var selection = selector.selectEntries(projected, path);
            if (selection != null) return selectEntries(projected, fields, path, selection);
        }
        return projected;
    }

    private static Map<String, Object> project(Object target, String path, TargetResource resource,
                                               List<Field> fields, boolean selectChildren) {
        Map<String, Object> result = new TreeMap<>();
        if (resource != null) {
            result.put("apiVersion", resource.apiVersion());
            result.put("kind", resource.kind());
        }
        for (Field field : fields) {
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
                        case OBJECT -> childDocument(requireType(meta.valueType(), value, location), location,
                                selectChildren);
                        case OBJECT_LIST, SCALAR_LIST -> list(meta, value, location, selectChildren);
                        case MAP -> map(meta, value, location);
                        case SCALAR -> scalar(meta.valueType(), value, location);
                    };
                    result.put(meta.name(), wire);
                }
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static Map<String, Object> selectEntries(Map<String, Object> projected, List<Field> fields, String path,
                                                     TargetWireProjection.EntrySelection selection) {
        String name = selection.field();
        TargetField meta = fields.stream().map(field -> field.getAnnotation(TargetField.class))
                .filter(field -> field.name().equals(name)).findFirst().orElseThrow(() ->
                        new IllegalArgumentException(path + ": unknown selected wire field '" + name + "'"));
        String location = TargetValues.pointer(path, name);
        if (meta.shape() != FieldShape.OBJECT_LIST)
            throw failure(location, meta, "entry selection requires an OBJECT_LIST field");
        if (!(projected.get(name) instanceof List<?> original))
            throw failure(location, meta, "entry selection requires a present object list");

        List<?> positions;
        try {
            positions = List.copyOf(selection.positions());
        } catch (NullPointerException exception) {
            throw failure(location, meta, "entry selection requires non-null positions");
        }

        List<Object> retained = new ArrayList<>(positions.size());
        int previous = -1;
        for (Object value : positions) {
            if (!(value instanceof Integer position) || position < 0 || position >= original.size()
                    || position <= previous)
                throw failure(location, meta, "entry positions must be integers in range and strictly increasing");
            retained.add(original.get(position));
            previous = position;
        }

        Map<String, Object> result = new TreeMap<>(projected);
        result.put(name, List.copyOf(retained));
        return Collections.unmodifiableMap(result);
    }

    private static List<Object> list(TargetField meta, Object group, String path, boolean selectChildren) {
        Object elements = getter(group, "elements", path);
        if (!(elements instanceof List<?> values))
            throw failure(path, meta, "list group has no List elements");
        List<Object> result = new ArrayList<>(values.size());
        for (int i = 0; i < values.size(); i++) {
            String location = TargetValues.pointer(path, i);
            Object value = values.get(i);
            result.add(meta.shape() == FieldShape.OBJECT_LIST
                    ? childDocument(requireType(meta.valueType(), value, location), location, selectChildren)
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
