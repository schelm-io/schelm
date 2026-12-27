// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.renderexec.RunKey;
import io.schelm.renderexec.RunValues;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Resolves intentional method provisions for one selected view type. */
public final class ProvidedMethods {
    private ProvidedMethods() {}

    public record Provision<T>(RunKey<T> key, Method declaration) {
        public T read(Object view) throws ReflectiveOperationException {
            try {
                return key.type().cast(accessor(view).invoke(view));
            } catch (InvocationTargetException failure) {
                if (failure.getCause() instanceof RuntimeException runtime) throw runtime;
                if (failure.getCause() instanceof Error error) throw error;
                throw failure;
            }
        }

        private Method accessor(Object view) throws ReflectiveOperationException {
            if (declaration.canAccess(view)) return declaration;
            // A public getter may be declared by a package-private parent of a public interface.
            var implementation = view.getClass().getMethod(declaration.getName());
            if (implementation.canAccess(view)) return implementation;
            if (declaration.trySetAccessible()) return declaration;
            throw new IllegalAccessException("Cannot invoke @Provides method: " + declaration);
        }

        void publish(Object view, RunValues shared) throws ReflectiveOperationException {
            shared.value(key, read(view));
        }
    }

    public static List<Provision<?>> forType(Class<?> viewType) {
        var methods = new LinkedHashMap<String, Provision<?>>();
        addDeclared(viewType, methods);
        var visited = new HashSet<Class<?>>();
        for (Class<?> type = viewType; type != null; type = type.getSuperclass()) {
            for (var contract : type.getInterfaces()) addInterface(contract, visited, methods);
        }
        return List.copyOf(methods.values());
    }

    private static void addInterface(Class<?> contract, Set<Class<?>> visited, Map<String, Provision<?>> methods) {
        if (!visited.add(contract)) return;
        addDeclared(contract, methods);
        for (var parent : contract.getInterfaces()) addInterface(parent, visited, methods);
    }

    private static void addDeclared(Class<?> owner, Map<String, Provision<?>> methods) {
        Arrays.stream(owner.getDeclaredMethods())
                .filter(method -> !method.isBridge() && method.isAnnotationPresent(Provides.class))
                .sorted(Comparator.comparing(Method::toGenericString))
                .forEach(method -> {
                    var provision = from(method);
                    // A zero-argument getter has one dispatch slot, even through multiple interfaces.
                    var earlier = methods.putIfAbsent(method.getName(), provision);
                    if (earlier != null && !earlier.key().equals(provision.key()))
                        throw new IllegalArgumentException("Conflicting @Provides declarations for " + method.getName()
                                + ": " + earlier.declaration() + " and " + method);
                });
    }

    private static boolean isInstanceMember(Method method) {
        return Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers());
    }

    private static Provision<?> from(Method method) {
        if (!isInstanceMember(method) || method.getParameterCount() != 0 || method.getReturnType().isPrimitive())
            throw new IllegalArgumentException("@Provides requires a public instance method with no arguments"
                    + " and a reference return type: " + method);
        Provides annotation = method.getAnnotation(Provides.class);
        Class<?> contract = annotation.type() == Void.class ? method.getReturnType() : annotation.type();
        if (!contract.isAssignableFrom(method.getReturnType()))
            throw new IllegalArgumentException("@Provides return type is not assignable to " + contract.getName()
                    + ": " + method);
        var key = annotation.value().equals(Requires.DEFAULT_NAME) ? RunKey.forType(contract)
                : new RunKey<>(annotation.value(), contract);
        return new Provision<>(key, method);
    }
}
