// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import com.blackbuild.klum.ast.Key;
import com.blackbuild.klum.ast.Required;
import com.blackbuild.klum.ast.Struct;
import com.fasterxml.jackson.core.JsonProcessingException;
import jakarta.validation.constraints.Size;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Bounded advice from trusted host Schemas after construction rejects input. */
final class DescriptorDiagnostics {
    private static final Set<Class<?>> SECTIONS = Set.of(GitOpsDescriptor.class, PackageSelection.class,
            ModelSources.class, RenderSelection.class, GitOpsRepository.class, RegisteredDeployment.class,
            RegisteredScope.class, RegisteredOperations.class, RegisteredRelease.class, GitOpsRelease.class,
            ReleaseApplication.class, RepositoryStage.class, OperationsProject.class, OperationsProfile.class,
            OperationsStage.class, SharedOperationsFragment.class, StageOperationsFragment.class, OperationsRoute.class,
            ApplicationOperationsGrant.class, ApplicationOperationsChanges.class);
    private static final int MAX_FACTS = 16;
    private static final int MAX_ENTRIES = 24;

    private DescriptorDiagnostics() {}

    static DescriptorProblem describe(Class<?> schema, File source, String relativeName, Map<?, ?> parsed, Throwable cause) {
        List<String> facts = new ArrayList<>();
        if (!source.isFile()) {
            facts.add("file is missing or is not a regular file");
        } else if (!source.canRead()) {
            facts.add("file is not readable; check filesystem access");
        } else if (parsed == null) {
            facts.add("expected a YAML mapping; check syntax, indentation and duplicate members");
            addYamlLocation(facts, cause);
        } else {
            describeSection(schema, parsed, "", facts);
            if (facts.isEmpty()) facts.add("construction failed; check descriptor schema constraints");
        }
        return new DescriptorProblem(relativeName, facts, !source.isFile() || !source.canRead(), cause);
    }

    private static void addYamlLocation(List<String> facts, Throwable cause) {
        var visited = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        Throwable current = cause;
        for (int depth = 0; current != null && depth < 8 && visited.add(current); depth++, current = current.getCause()) {
            if (current instanceof JsonProcessingException jackson) {
                var location = jackson.getLocation();
                if (location != null && location.getLineNr() > 0 && location.getColumnNr() > 0) {
                    facts.add("YAML error at line " + location.getLineNr() + ", column " + location.getColumnNr());
                    return;
                }
            }
        }
    }

    private static void describeSection(Class<?> schema, Map<?, ?> input, String prefix, List<String> facts) {
        var fields = schemaFields(schema);
        var admitted = fields.stream().map(DescriptorDiagnostics::memberName).toList();
        if (input.keySet().stream().anyMatch(key -> !(key instanceof String) || !admitted.contains(key))) {
            facts.add("unknown member under " + (prefix.isEmpty() ? "<root>" : prefix)
                    + "; admitted members: " + String.join(", ", admitted));
        }
        addPolicyAdvice(schema, input, prefix, facts);
        for (var field : fields) {
            if (facts.size() >= MAX_FACTS) return;
            String name = memberName(field);
            String member = prefix.isEmpty() ? name : prefix + "." + name;
            boolean mandatoryText = field.isAnnotationPresent(MandatoryInput.class);
            boolean required = mandatoryText || field.isAnnotationPresent(Required.class)
                    || field.isAnnotationPresent(Struct.Required.class);
            Object value = input.get(name);
            if (value == null) {
                if (required) facts.add(member + (field.getType() == String.class
                        ? " is required and must contain nonblank text"
                        : " is required and must be " + expectedType(field.getType())));
            } else if (field.getType() == Map.class && value instanceof Map<?, ?> entries) {
                describeMapping(field, entries, member, facts);
            } else if (field.getType() == List.class && value instanceof List<?> entries) {
                var size = field.getAnnotation(Size.class);
                if (size != null && entries.size() < size.min()) facts.add(member + " must contain at least " + size.min() + " entry");
                Class<?> element = elementType(field, 0);
                for (int i = 0; i < Math.min(entries.size(), MAX_ENTRIES) && facts.size() < MAX_FACTS; i++)
                    describeValue(element, entries.get(i), member + "[" + (i + 1) + "]", facts);
            } else {
                describeValue(field.getType(), value, member, facts);
                if (mandatoryText && value instanceof String text && text.isBlank()) facts.add(member + " must not be blank");
            }
        }
    }

    private static List<Field> schemaFields(Class<?> schema) {
        var fields = new ArrayList<Field>();
        for (Class<?> type = schema; SECTIONS.contains(type); type = type.getSuperclass()) {
            for (var field : type.getDeclaredFields()) {
                Class<?> value = field.getType();
                if (!field.isSynthetic() && !Modifier.isStatic(field.getModifiers()) && !field.isAnnotationPresent(Key.class)
                        && (value == String.class || value == Boolean.class || value == LockMode.class
                            || value == Map.class || value == List.class || SECTIONS.contains(value)))
                    fields.add(field);
            }
        }
        fields.sort(Comparator.comparing(DescriptorDiagnostics::memberName));
        return fields;
    }

    private static String memberName(Field field) {
        var name = field.getAnnotation(Struct.Name.class);
        return name == null ? field.getName() : name.value();
    }

    private static void describeMapping(Field field, Map<?, ?> entries, String member, List<String> facts) {
        var size = field.getAnnotation(Size.class);
        if (size != null && entries.size() < size.min()) facts.add(member + " must contain at least " + size.min() + " entry");
        Class<?> element = elementType(field, 1);
        int position = 0;
        for (var entry : entries.entrySet()) {
            if (position == MAX_ENTRIES || facts.size() >= MAX_FACTS) break;
            // Do not display authored keys or values. One-based positions locate bad entries.
            String item = member + "[" + (++position) + "]";
            if (!(entry.getKey() instanceof String key) || SECTIONS.contains(element) && !GitOpsRepository.validName(key))
                facts.add(item + " has an invalid name");
            describeValue(element, entry.getValue(), item, facts);
        }
    }

    private static Class<?> elementType(Field field, int index) {
        return (Class<?>) ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[index];
    }

    private static void describeValue(Class<?> type, Object value, String member, List<String> facts) {
        if (SECTIONS.contains(type) && value instanceof Map<?, ?> input) {
            describeSection(type, input, member, facts);
        } else if (type == LockMode.class) {
            if (!"required".equals(value) && !"optional".equals(value))
                facts.add(member + " must be required or optional");
        } else if (value == null || !type.isInstance(value)) {
            facts.add(member + " must be " + (type == String.class ? "text" : expectedType(type)));
        }
    }

    private static String expectedType(Class<?> type) {
        if (type == String.class) return "nonblank text";
        if (type == Boolean.class) return "a Boolean";
        if (type == List.class) return "a list";
        return "a mapping";
    }

    private static void addPolicyAdvice(Class<?> schema, Map<?, ?> input, String member, List<String> facts) {
        if (schema == RepositoryStage.class && Boolean.TRUE.equals(input.get("production")) && "optional".equals(input.get("lock")))
            facts.add(member + ".lock: Production requires a lock");
        if (schema == GitOpsRepository.class && input.get("activeStage") instanceof String stage
                && input.get("stages") instanceof Map<?, ?> stages && !stages.containsKey(stage))
            facts.add("activeStage must name a configured stage");
        if (schema == OperationsRoute.class && (input.get("fileName") == null) == (input.get("suffix") == null))
            facts.add(member + " requires exactly one of fileName and suffix");
        if (schema == RegisteredScope.class && input.containsKey("defaults") && input.get("defaults") == null)
            facts.add(member + ".defaults must be text");
    }
}
