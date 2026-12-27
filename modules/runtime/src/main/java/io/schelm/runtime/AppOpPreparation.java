// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import io.schelm.api.Application;
import io.schelm.api.Environment;
import io.schelm.api.PackageMetadata;
import io.schelm.distribution.PreparedProduct;
import io.schelm.renderexec.PreparedValues;
import io.schelm.renderer.AppOpPreparer;
import io.schelm.renderer.AppOpProvider;
import io.schelm.renderer.PreparedAppOp;
import io.schelm.renderscript.ProvidedMethods;
import java.util.ArrayList;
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
        var methods = ProvidedMethods.forType(view.getClass());
        var values = new ArrayList<PreparedValues.Value>();
        if (view instanceof AppOpProvider provider) {
            if (!methods.isEmpty())
                throw new IllegalArgumentException("AppOp must choose either declared @Provides methods or AppOpProvider");
            values.addAll(provider.providedViews());
        } else {
            for (var method : methods) {
                values.add(new PreparedValues.Value(method.key(), method.read(view), method.declaration().getName()));
            }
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
}
