// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import com.blackbuild.annodocimal.annotations.AnnoDoc;
import com.blackbuild.annodocimal.annotations.InlineJavadocs;
import com.blackbuild.annodocimal.ast.Documentation;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Parameter;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
            var parsed = parse(javadoc);
            return text(Stream.concat(parsed.getSummary().stream(),
                    parsed.getBlocks().stream().map(Documentation.Block::getText)).collect(Collectors.joining(" ")));
        }
        var constructor = view.constructor();
        var doc = constructor.getDeclaredAnnotation(AnnoDoc.class);
        String javadoc = doc == null
                ? javaDocs.computeIfAbsent(constructor.getDeclaringClass(), ignored -> originalDocs(view))
                    .getProperty("method.<init>(" + Arrays.stream(constructor.getParameters())
                            .map(PreparationDocumentation::processorType).collect(Collectors.joining(",")) + ")")
                : doc.value();
        return text(parse(javadoc).getParameters().get(constructor.getParameters()[position].getName()));
    }

    private static Properties originalDocs(SelectedPreparation.Occurrence view) {
        var result = new Properties();
        if (view.member() == null) return result;
        String resource = view.constructor().getDeclaringClass().getName().replace('.', '/') + InlineJavadocs.JAVADOC_PROPERTIES_SUFFIX;
        // ClassDocExtractor opens a loader resource. Keep fallback reads in this exact verified member.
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

    private static Documentation parse(String raw) {
        if (raw == null || raw.length() > MAX_RESOURCE_BYTES) return Documentation.empty();
        try {
            return Documentation.parse(raw);
        } catch (IllegalArgumentException unavailable) {
            return Documentation.empty();
        }
    }

    /** Match the Java processor's erased declared types and javac upper-bound spelling. */
    private static String processorType(Parameter parameter) {
        Type type = parameter.getParameterizedType();
        if (type instanceof TypeVariable<?> variable) {
            var bounds = variable.getBounds();
            String implicitObject = bounds.length > 1 && parameter.getType().isInterface() ? "java.lang.Object&" : "";
            return implicitObject + Arrays.stream(bounds).map(PreparationDocumentation::canonicalType).collect(Collectors.joining("&"));
        }
        if (type instanceof GenericArrayType) return canonicalType(type);
        return parameter.getType().getCanonicalName();
    }

    private static String canonicalType(Type type) {
        if (type instanceof Class<?> declared) return declared.getCanonicalName();
        return type.getTypeName().replace('$', '.').replace(", ", ",");
    }

    static String text(String value) {
        if (value == null) return null;
        String bounded = value.substring(0, Math.min(MAX_TEXT, value.length()))
                .replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ").strip();
        return bounded.isEmpty() ? null : bounded;
    }
}
