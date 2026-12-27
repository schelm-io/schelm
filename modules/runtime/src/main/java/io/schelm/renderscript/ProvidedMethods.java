// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.renderexec.PreparedProvisionFailure;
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

import static io.schelm.renderexec.PreparedProvisionFailure.Reason.*;

/** Resolves intentional method provisions for one selected view type. */
public final class ProvidedMethods {
    private ProvidedMethods() {}

    public record Provision<T>(RunKey<T> key, Method declaration) {
        public String relationship() {
            return declaration.getDeclaringClass().getName() + "#" + declaration.getName();
        }

        private PreparedProvisionFailure.Declaration diagnostic() {
            return PreparedProvisionFailure.Declaration.of(key, relationship());
        }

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
                        throw new PreparedProvisionFailure(CONFLICTING_DECLARATIONS, provision.diagnostic(), earlier.diagnostic());
                });
    }

    private static boolean isInstanceMember(Method method) {
        return Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers());
    }

    private static Provision<?> from(Method method) {
        Provides annotation = method.getAnnotation(Provides.class);
        Class<?> contract = annotation.type() == Void.class ? method.getReturnType() : annotation.type();
        var key = annotation.value().equals(Requires.DEFAULT_NAME) && !contract.isPrimitive()
                ? RunKey.forType(contract) : new RunKey<>(annotation.value(), contract);
        var provision = new Provision<>(key, method);
        if (!isInstanceMember(method) || method.getParameterCount() != 0 || method.getReturnType().isPrimitive())
            throw new PreparedProvisionFailure(INVALID_METHOD, provision.diagnostic(), null);
        if (!contract.isAssignableFrom(method.getReturnType()))
            throw new PreparedProvisionFailure(INCOMPATIBLE_RETURN, provision.diagnostic(), null);
        return provision;
    }
}
