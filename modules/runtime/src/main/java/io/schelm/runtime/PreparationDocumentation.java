// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import com.blackbuild.annodocimal.annotations.AnnoDoc;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.jar.JarFile;
import java.util.stream.Collectors;

/** Reads prose from the admitted declaration and its original defining JAR. */
final class PreparationDocumentation {
    private static final int MAX_RESOURCE_BYTES = 64 * 1024;
    private static final int MAX_TEXT = 512;
    private final Map<Class<?>, Properties> javaDocs = new HashMap<>();

    String requirement(SelectedPreparation.Occurrence view, SelectedPreparation.Requirement input, int position) {
        if (input.declaration() instanceof Field field) {
            var doc = field.getDeclaredAnnotation(AnnoDoc.class);
            String javadoc = doc == null ? javaDocs.computeIfAbsent(field.getDeclaringClass(), ignored -> originalDocs(view))
                    .getProperty("field." + field.getName()) : doc.value();
            return javadoc == null ? null : text(body(javadoc));
        }
        var constructor = view.constructor();
        var doc = constructor.getDeclaredAnnotation(AnnoDoc.class);
        String javadoc = doc == null
                ? javaDocs.computeIfAbsent(constructor.getDeclaringClass(), ignored -> originalDocs(view))
                    .getProperty("method.<init>(" + Arrays.stream(constructor.getParameterTypes())
                            .map(Class::getCanonicalName).collect(Collectors.joining(",")) + ")")
                : doc.value();
        return javadoc == null ? null : parameter(javadoc, constructor.getParameters()[position].getName());
    }

    private static Properties originalDocs(SelectedPreparation.Occurrence view) {
        var result = new Properties();
        if (view.member() == null) return result;
        String resource = view.constructor().getDeclaringClass().getName().replace('.', '/') + "__annodoc.properties";
        try (var jar = new JarFile(view.owner().toFile())) {
            var entry = jar.getJarEntry(resource);
            if (entry == null || entry.getSize() > MAX_RESOURCE_BYTES) return result;
            try (var stream = jar.getInputStream(entry)) {
                byte[] bytes = stream.readNBytes(MAX_RESOURCE_BYTES + 1);
                if (bytes.length <= MAX_RESOURCE_BYTES) result.load(new ByteArrayInputStream(bytes));
            }
        } catch (IOException | IllegalArgumentException unavailable) {
            result.clear();
        }
        return result;
    }

    private static String body(String doc) {
        return doc.lines().map(String::strip).takeWhile(line -> !line.startsWith("@"))
                .collect(Collectors.joining(" "));
    }

    private static String parameter(String doc, String name) {
        boolean collecting = false;
        var prose = new StringBuilder();
        for (String line : (Iterable<String>) doc.lines()::iterator) {
            String trimmed = line.strip();
            if (trimmed.startsWith("@")) {
                if (collecting) break;
                String[] parts = trimmed.split("\\s+", 3);
                collecting = parts.length >= 2 && parts[0].equals("@param") && parts[1].equals(name);
                if (collecting && parts.length == 3) prose.append(parts[2]);
            } else if (collecting && !trimmed.isEmpty()) {
                prose.append(' ').append(trimmed);
            }
            if (prose.length() >= MAX_TEXT) break;
        }
        return text(prose.toString());
    }

    static String text(String value) {
        if (value == null) return null;
        String bounded = value.substring(0, Math.min(MAX_TEXT, value.length()))
                .replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ").strip();
        return bounded.isEmpty() ? null : bounded;
    }
}
