// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import com.blackbuild.klum.ast.Converter;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.*;

/** Transitional declared-factory origin projection pending KlumAST #1152; invocation route is unavailable. */
final class AuthoredConversionDiagnostic {
    private AuthoredConversionDiagnostic() {}

    static List<ModelRenderFailure.ValidationDiagnostic> project(Throwable failure, ClassLoader loader, List<File> packageJars) {
        try {
            Set<Path> admitted = new HashSet<>();
            for (File jar : packageJars) admitted.add(jar.toPath().toAbsolutePath().normalize());
            var visited = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
            for (Throwable current = failure; current != null && visited.size() < 12 && visited.add(current); current = current.getCause()) {
                // Expected rejection type at a declared factory; this does not establish how it was invoked.
                if (current.getClass() != IllegalArgumentException.class) continue;
                var frames = current.getStackTrace();
                if (frames.length == 0) continue;
                var origin = frames[0];
                Class<?> type = Class.forName(origin.getClassName(), false, loader);
                var source = type.getProtectionDomain().getCodeSource();
                if (type.getClassLoader() != loader || source == null || !source.getLocation().getProtocol().equals("file")
                        || !admitted.contains(Path.of(source.getLocation().toURI()).toAbsolutePath().normalize())) continue;
                if (!converter(type, origin.getMethodName())) continue;
                String message = current.getMessage();
                return List.of(new ModelRenderFailure.ValidationDiagnostic(
                        "declared converter " + ModelValidationDiagnostics.text(type.getName(), 120) + "."
                                + ModelValidationDiagnostics.text(origin.getMethodName(), 120) + "()",
                        message == null || message.isBlank() ? "declared factory reported an input rejection; Model member metadata unavailable; invocation route unavailable"
                                : ModelValidationDiagnostics.text(message, 240) + "; Model member metadata unavailable; invocation route unavailable"));
            }
        } catch (Exception | LinkageError | AssertionError unavailable) {
            // Optional advice never replaces the original failure, loads source text or initializes classes.
        }
        return List.of();
    }

    private static boolean converter(Class<?> type, String name) {
        // Stack frames have no overload descriptor. Refuse mixed or non-admissible overload families.
        if (name.equals("<init>")) return false;
        boolean found = false;
        for (Method method : type.getDeclaredMethods()) {
            if (!method.getName().equals(name) || method.isSynthetic()) continue;
            if (!Modifier.isPublic(method.getModifiers()) || !Modifier.isStatic(method.getModifiers())
                    || method.getReturnType() == void.class || !scalarParameters(method.getParameterTypes())) return false;
            if (!method.isAnnotationPresent(Converter.class) && !type.isAnnotationPresent(Converter.class)) return false;
            found = true;
        }
        return found;
    }

    private static boolean scalarParameters(Class<?>[] types) {
        return types.length > 0 && Arrays.stream(types).allMatch(type -> type == String.class || type.isPrimitive()
                || type == Boolean.class || type == Character.class || Number.class.isAssignableFrom(type) || type.isEnum());
    }
}
