// SPDX-License-Identifier: Apache-2.0
package io.schelm.binding;

import io.schelm.renderexec.PreparedProvisionFailure;
import io.schelm.renderexec.RunKey;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static io.schelm.renderexec.PreparedProvisionFailure.Reason.*;

/** Inspects intentional publications on a selected owner and reads its completed original. */
public final class ProvisionDeclarations {
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]{0,127}");

    private ProvisionDeclarations() {}

    public record Declaration(Class<?> contract, String name, Method selector, Method getter, String relationship) {
        public RunKey<?> staticKey() {
            if (selector != null) throw failure(DYNAMIC_SCRIPT_PROVISION);
            return name.equals(BindingNames.DEFAULT_NAME) ? RunKey.forType(contract) : new RunKey<>(name, contract);
        }

        public Object read(Object owner, Reads reads) {
            Object value = getter == null ? owner : reads.value(owner, getter, this, UNREADABLE_PROVISION);
            if (value == null) throw failure(NULL_VALUE);
            if (!contract.isInstance(value)) throw failure(INCOMPATIBLE_VALUE);
            return value;
        }

        public List<RunKey<?>> keys(Object owner, Reads reads) {
            if (selector == null) return List.of(staticKey());
            var keys = new ArrayList<RunKey<?>>();
            for (String key : reads.keys(owner, this)) keys.add(new RunKey<>(key, contract));
            return List.copyOf(keys);
        }

        private PreparedProvisionFailure.Declaration diagnostic() {
            RunKey<?> key = selector == null && name.equals(BindingNames.DEFAULT_NAME) && !contract.isPrimitive()
                    ? RunKey.forType(contract) : new RunKey<>(name, contract);
            return PreparedProvisionFailure.Declaration.of(key, relationship);
        }

        private PreparedProvisionFailure failure(PreparedProvisionFailure.Reason reason) {
            return new PreparedProvisionFailure(reason, diagnostic(), null);
        }

        private Object invoke(Method method, Object owner, PreparedProvisionFailure.Reason reason) {
            try {
                if (!method.canAccess(owner) && !method.trySetAccessible()) throw failure(reason);
                return method.invoke(owner);
            } catch (InvocationTargetException exception) {
                if (exception.getCause() instanceof VirtualMachineError fatal) throw fatal;
                if (exception.getCause() instanceof ThreadDeath fatal) throw fatal;
                if (reason == UNREADABLE_PROVISION) {
                    if (exception.getCause() instanceof RuntimeException runtime) throw runtime;
                    if (exception.getCause() instanceof Error error) throw error;
                }
                throw failure(reason);
            } catch (ReflectiveOperationException | SecurityException exception) {
                throw failure(reason);
            }
        }
    }

    /** Getter results and selector snapshots for one collection or checked export boundary. */
    public static final class Reads {
        private record Result(Object value) {}

        private final Map<Object, Map<String, Result>> values = new IdentityHashMap<>();
        private final Map<Object, Map<String, List<String>>> keySnapshots = new IdentityHashMap<>();

        private Object value(Object owner, Method method, Declaration declaration, PreparedProvisionFailure.Reason reason) {
            return values.computeIfAbsent(owner, ignored -> new HashMap<>())
                    .computeIfAbsent(method.getName(), ignored -> new Result(declaration.invoke(method, owner, reason))).value();
        }

        private List<String> keys(Object owner, Declaration declaration) {
            Method selector = declaration.selector();
            return keySnapshots.computeIfAbsent(owner, ignored -> new HashMap<>())
                    .computeIfAbsent(selector.getName(), ignored ->
                            snapshot(value(owner, selector, declaration, UNREADABLE_SELECTOR), declaration));
        }

        private static List<String> snapshot(Object value, Declaration declaration) {
            if (declaration.selector().getReturnType() == String.class)
                return List.of(key(value, declaration));
            if (!(value instanceof Collection<?> collection) || collection.isEmpty())
                throw declaration.failure(INVALID_SELECTOR_VALUE);
            var keys = new LinkedHashSet<String>();
            for (Object element : collection) {
                if (!keys.add(key(element, declaration))) throw declaration.failure(DUPLICATE_SELECTOR_KEY);
            }
            return List.copyOf(keys);
        }

        private static String key(Object value, Declaration declaration) {
            if (!(value instanceof String text) || !RunKey.isQualifiedName(text))
                throw declaration.failure(INVALID_SELECTOR_VALUE);
            return text;
        }
    }

    public static List<Declaration> self(Class<?> type) {
        return Arrays.stream(type.getDeclaredAnnotationsByType(Provides.class))
                .map(annotation -> admit(type, type, annotation, null))
                .toList();
    }

    public static List<Declaration> getters(Class<?> type) {
        var methods = new LinkedHashMap<String, Declaration>();
        collect(type, new HashSet<>(), methods);
        return List.copyOf(methods.values());
    }

    private static void collect(Class<?> type, Set<Class<?>> visited, Map<String, Declaration> methods) {
        if (type == null || !visited.add(type)) return;
        Arrays.stream(type.getDeclaredMethods())
                .filter(method -> !method.isBridge() && !method.isSynthetic())
                .sorted(Comparator.comparing(Method::toGenericString))
                .forEach(method -> {
                    for (var annotation : method.getDeclaredAnnotationsByType(Provides.class)) {
                        var declaration = admit(type, method.getReturnType(), annotation, method);
                        var earlier = methods.putIfAbsent(method.getName(), declaration);
                        if (earlier != null)
                            throw new PreparedProvisionFailure(CONFLICTING_DECLARATIONS,
                                    declaration.diagnostic(), earlier.diagnostic());
                    }
                });
        collect(type.getSuperclass(), visited, methods);
        for (Class<?> parent : type.getInterfaces()) collect(parent, visited, methods);
    }

    private static Declaration admit(Class<?> owner, Class<?> valueType, Provides annotation, Method getter) {
        Class<?> contract = annotation.type() == Void.class ? valueType : annotation.type();
        String name = annotation.value();
        String relationship = owner.getName() + (getter == null ? "" : "#" + getter.getName());
        var declaration = new Declaration(contract, name, null, getter, relationship);
        if (getter != null && (!publicInstance(getter) || getter.getParameterCount() != 0 || valueType.isPrimitive()))
            throw declaration.failure(INVALID_METHOD);
        if (!contract.isAssignableFrom(valueType))
            throw declaration.failure(INCOMPATIBLE_RETURN);
        if (!annotation.from().equals(BindingNames.NO_SELECTOR)) {
            if (!name.equals(BindingNames.DEFAULT_NAME)) throw declaration.failure(CONFLICTING_KEY_SOURCES);
            Method selector = selector(owner, annotation.from(), declaration);
            return new Declaration(contract, name, selector, getter, relationship + " via " + selector.getName());
        }
        if (!name.equals(BindingNames.DEFAULT_NAME) && !RunKey.isQualifiedName(name))
            throw declaration.failure(INVALID_KEY);
        return declaration;
    }

    private static Method selector(Class<?> owner, String property, Declaration declaration) {
        if (!IDENTIFIER.matcher(property).matches()) throw declaration.failure(INVALID_SELECTOR);
        String getterName = "get" + Character.toUpperCase(property.charAt(0)) + property.substring(1);
        // Keep the property name case-sensitive, including JavaBeans acronyms.
        String beanName = Character.isUpperCase(getterName.charAt(3)) && getterName.length() > 4
                && Character.isUpperCase(getterName.charAt(4)) ? getterName.substring(3)
                : Character.toLowerCase(getterName.charAt(3)) + getterName.substring(4);
        if (!beanName.equals(property)) throw declaration.failure(INVALID_SELECTOR);
        List<Method> candidates = Arrays.stream(owner.getMethods())
                .filter(method -> method.getName().equals(getterName) && method.getParameterCount() == 0
                        && !method.isBridge() && !method.isSynthetic())
                .toList();
        if (candidates.size() != 1 || !publicInstance(candidates.getFirst()))
            throw declaration.failure(INVALID_SELECTOR);
        Method method = candidates.getFirst();
        if (method.getReturnType() == String.class) return method;
        if (!Collection.class.isAssignableFrom(method.getReturnType())
                || !resolvedCollection(owner, method, Map.of()))
            throw declaration.failure(INVALID_SELECTOR_TYPE);
        return method;
    }

    private static boolean publicInstance(Method method) {
        return Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers());
    }

    private static boolean resolvedCollection(Type type, Method method, Map<TypeVariable<?>, Type> bindings) {
        Class<?> raw = rawType(type);
        var resolved = typeBindings(type, bindings);
        if (raw == method.getDeclaringClass()) return stringCollection(method.getGenericReturnType(), resolved);
        for (Type parent : raw.getGenericInterfaces()) {
            if (method.getDeclaringClass().isAssignableFrom(rawType(parent)) && resolvedCollection(parent, method, resolved))
                return true;
        }
        Type parent = raw.getGenericSuperclass();
        return parent != null && method.getDeclaringClass().isAssignableFrom(rawType(parent))
                && resolvedCollection(parent, method, resolved);
    }

    private static boolean stringCollection(Type type, Map<TypeVariable<?>, Type> bindings) {
        type = resolve(type, bindings);
        if (!(type instanceof Class<?> || type instanceof ParameterizedType)) return false;
        Class<?> raw = rawType(type);
        var resolved = typeBindings(type, bindings);
        if (raw == Collection.class) return resolve(raw.getTypeParameters()[0], resolved) == String.class;
        for (Type parent : raw.getGenericInterfaces()) {
            if (Collection.class.isAssignableFrom(rawType(parent)) && stringCollection(parent, resolved)) return true;
        }
        Type parent = raw.getGenericSuperclass();
        return parent != null && Collection.class.isAssignableFrom(rawType(parent)) && stringCollection(parent, resolved);
    }

    private static Class<?> rawType(Type type) {
        return type instanceof ParameterizedType parameterized ? (Class<?>) parameterized.getRawType() : (Class<?>) type;
    }

    private static Map<TypeVariable<?>, Type> typeBindings(Type type, Map<TypeVariable<?>, Type> bindings) {
        if (!(type instanceof ParameterizedType parameterized)) return bindings;
        var result = new HashMap<>(bindings);
        var parameters = rawType(type).getTypeParameters();
        var arguments = parameterized.getActualTypeArguments();
        for (int i = 0; i < parameters.length; i++) result.put(parameters[i], resolve(arguments[i], bindings));
        return result;
    }

    private static Type resolve(Type type, Map<TypeVariable<?>, Type> bindings) {
        return type instanceof TypeVariable<?> variable ? bindings.getOrDefault(variable, variable) : type;
    }
}
