// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import io.schelm.api.Application;
import io.schelm.api.Environment;
import io.schelm.api.PackageMetadata;
import io.schelm.distribution.PreparedProduct;
import io.schelm.renderexec.PreparedValues;
import io.schelm.renderexec.RunKey;
import io.schelm.renderer.AppOpPreparer;
import io.schelm.renderer.AppOpProvider;
import io.schelm.renderer.PreparedAppOp;
import io.schelm.renderscript.Provides;
import io.schelm.renderscript.Requires;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;

/** Admits one Package-owned preparer and reads its intentional provisions once after preparation. */
public final class AppOpPreparation {
    private AppOpPreparation() {}

    static AppOpPreparer<?, ?> admit(PreparedProduct product, ClassLoader loader) throws ReflectiveOperationException {
        String name = product.descriptor().preparerType();
        if (name == null) return null;
        var type = Class.forName(name, false, loader).asSubclass(AppOpPreparer.class);
        PackageRendererLoader.requireRootSource(type, product.role("preparerJar"), "preparerJar");
        return type.getConstructor().newInstance();
    }


    public static <A extends Application, E extends Environment> PreparedAppOp prepare(AppOpPreparer<A, E> preparer,
            PackageMetadata metadata, A application, E environment, ClassLoader loader) throws ReflectiveOperationException {
        var view = Objects.requireNonNull(preparer.prepare(metadata, application, environment), "Joint preparer returned no view");
        var methods = Arrays.stream(view.getClass().getDeclaredMethods())
                .filter(method -> !method.isBridge() && method.isAnnotationPresent(Provides.class))
                .sorted(Comparator.comparing(Method::toGenericString)).toList();
        var values = new ArrayList<PreparedValues.Value>();
        if (view instanceof AppOpProvider provider) {
            if (!methods.isEmpty())
                throw new IllegalArgumentException("AppOp must choose either declared @Provides methods or AppOpProvider");
            values.addAll(provider.providedViews());
        } else {
            for (var method : methods) values.add(provision(view, method));
        }
        var result = new PreparedValues(metadata.getId(), preparer.getClass().getName(), values);
        for (var provision : result.values()) {
            Class<?> contract = provision.key().type();
            if (Class.forName(contract.getName(), false, loader) != contract)
                throw new IllegalArgumentException("Prepared provision '" + provision.key().name()
                        + "' uses a different Class from the selected Package: " + contract.getName());
        }
        return new PreparedAppOp(view, result);
    }

    private static PreparedValues.Value provision(Object view, Method method) throws ReflectiveOperationException {
        if (!Modifier.isPublic(method.getModifiers()) || Modifier.isStatic(method.getModifiers())
                || method.getParameterCount() != 0 || method.getReturnType().isPrimitive())
            throw new IllegalArgumentException("AppOp @Provides requires a public instance method with no arguments"
                    + " and a reference return type: " + method);
        Provides annotation = method.getAnnotation(Provides.class);
        Class<?> contract = annotation.type() == Void.class ? method.getReturnType() : annotation.type();
        if (!contract.isAssignableFrom(method.getReturnType()))
            throw new IllegalArgumentException("AppOp @Provides return type is not assignable to " + contract.getName()
                    + ": " + method);
        var key = annotation.value().equals(Requires.DEFAULT_NAME) ? RunKey.forType(contract)
                : new RunKey<>(annotation.value(), contract);
        try {
            return new PreparedValues.Value(key, method.invoke(view), method.getName());
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof RuntimeException runtime) throw runtime;
            if (failure.getCause() instanceof Error error) throw error;
            throw failure;
        }
    }
}
