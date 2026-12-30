// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import com.blackbuild.klum.ast.Required;
import com.blackbuild.klum.ast.Struct;
import com.fasterxml.jackson.core.JsonProcessingException;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Bounded advice after the descriptor Schema rejects input. */
final class DescriptorDiagnostics {
    private static final Set<Class<?>> SECTIONS = Set.of(GitOpsDescriptor.class, PackageSelection.class,
            ModelSources.class, RenderSelection.class);

    private DescriptorDiagnostics() {}

    static DescriptorProblem describe(File source, String relativeName, Map<?, ?> parsed, Throwable cause) {
        List<String> facts = new ArrayList<>();
        if (!source.isFile()) {
            facts.add("file is missing or is not a regular file");
        } else if (!source.canRead()) {
            facts.add("file is not readable; check filesystem access");
        } else if (parsed == null) {
            facts.add("expected a YAML mapping; check syntax, indentation and duplicate members");
            var visited = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
            Throwable current = cause;
            for (int depth = 0; current != null && depth < 8 && visited.add(current); depth++, current = current.getCause()) {
                if (current instanceof JsonProcessingException jackson) {
                    var location = jackson.getLocation();
                    if (location != null && location.getLineNr() > 0 && location.getColumnNr() > 0) {
                        facts.add("YAML error at line " + location.getLineNr() + ", column " + location.getColumnNr());
                        break;
                    }
                }
            }
        } else {
            describeSection(GitOpsDescriptor.class, parsed, "", facts);
            if (facts.isEmpty()) facts.add("construction failed; check descriptor schema constraints");
        }
        return new DescriptorProblem(relativeName, facts, !source.isFile() || !source.canRead(), cause);
    }

    private static void describeSection(Class<?> schema, Map<?, ?> input, String prefix, List<String> facts) {
        var fields = Arrays.stream(schema.getDeclaredFields())
                .filter(field -> !field.isSynthetic() && !Modifier.isStatic(field.getModifiers()))
                .filter(field -> field.getType() == String.class || SECTIONS.contains(field.getType()) || field.getType() == Map.class)
                .sorted(Comparator.comparing(Field::getName)).toList();
        var admitted = fields.stream().map(Field::getName).toList();
        if (input.keySet().stream().anyMatch(key -> !(key instanceof String) || !admitted.contains(key))) {
            facts.add("unknown member under " + (prefix.isEmpty() ? "<root>" : prefix)
                    + "; admitted members: " + String.join(", ", admitted));
        }
        for (var field : fields) {
            String member = prefix.isEmpty() ? field.getName() : prefix + "." + field.getName();
            boolean text = field.getType() == String.class;
            boolean mandatoryText = field.isAnnotationPresent(MandatoryInput.class);
            boolean required = mandatoryText || field.isAnnotationPresent(Required.class)
                    || field.isAnnotationPresent(Struct.Required.class);
            Object value = input.get(field.getName());
            if (value == null) {
                if (required) facts.add(member + (text ? " is required and must contain nonblank text" : " is required and must be a mapping"));
            } else if (text) {
                if (!(value instanceof String string)) facts.add(member + " must be text");
                else if (mandatoryText && string.isBlank()) facts.add(member + " must not be blank");
            } else if (value instanceof Map<?, ?> section) {
                if (field.getType() != Map.class) describeSection(field.getType(), section, member, facts);
            } else {
                facts.add(member + " must be a mapping");
            }
        }
    }
}
