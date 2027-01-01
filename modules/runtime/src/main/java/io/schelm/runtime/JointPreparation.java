// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import io.schelm.api.Application;
import io.schelm.api.Environment;
import io.schelm.api.FactBindings;
import io.schelm.api.PackageMetadata;
import io.schelm.distribution.PreparedProduct;
import io.schelm.renderexec.PreparedProvisionFailure;
import io.schelm.renderexec.PreparedValues;
import io.schelm.renderer.JointPreparer;
import io.schelm.renderer.PreparedValueProvider;
import io.schelm.renderer.PreparationResult;
import io.schelm.binding.ProvisionDeclarations;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;

import static io.schelm.renderexec.PreparedProvisionFailure.Reason.*;

/** Admits one Package-owned preparer and reads its intentional provisions once after preparation. */
public final class JointPreparation {
    private JointPreparation() {}

    static Constructor<? extends JointPreparer> admit(PreparedProduct product, ClassLoader loader) throws ReflectiveOperationException {
        String name = product.descriptor().preparerType();
        if (name == null) return null;
        var type = Class.forName(name, false, loader).asSubclass(JointPreparer.class);
        PackageRendererLoader.requireRootSource(type, product.role("preparerJar"), "preparerJar");
        return type.getConstructor();
    }

    public static <A extends Application, E extends Environment> PreparationResult prepare(JointPreparer<A, E> preparer,
            PackageMetadata metadata, A application, E environment, FactBindings bindings, ClassLoader loader) throws ReflectiveOperationException {
        if (preparer == null) {
            if (bindings.hasAssignments())
                throw new IllegalArgumentException("Trivial preparation for '" + metadata.getId() + "' cannot consume Fact assignments");
            return null;
        }
        String packageId = metadata.getId();
        String preparerName = preparer.getClass().getName();
        try {
            var view = preparer.prepare(metadata, application, environment, bindings);
            bindings.verifyAllAssignmentsClaimed();
            if (view == null) throw new PreparedProvisionFailure(MISSING_VIEW, null, null);
            var result = new PreparedValues(packageId, preparerName, exportedValues(view));
            for (var provision : result.values()) verifyClassIdentity(provision, loader);
            return new PreparationResult(view, result);
        } catch (PreparedProvisionFailure failure) {
            throw failure.inPreparation(packageId, preparerName);
        }
    }

    private static List<PreparedValues.Value> exportedValues(Object view) throws ReflectiveOperationException {
        var methods = ProvisionDeclarations.getters(view.getClass());
        if (view instanceof PreparedValueProvider provider) {
            if (!methods.isEmpty()) throw new PreparedProvisionFailure(MIXED_DECLARATIONS, null, null);
            return provider.providedValues();
        }
        var values = new ArrayList<PreparedValues.Value>();
        var reads = new ProvisionDeclarations.Reads();
        for (var method : methods) {
            var keys = method.keys(view, reads);
            Object value = method.read(view, reads);
            for (var key : keys) values.add(new PreparedValues.Value(key, value, method.relationship()));
        }
        return values;
    }

    private static void verifyClassIdentity(PreparedValues.Value provision, ClassLoader loader) {
        Class<?> contract = provision.key().type();
        ClassNotFoundException missing = null;
        try {
            if (Class.forName(contract.getName(), false, loader) == contract) return;
        } catch (ClassNotFoundException failure) {
            missing = failure;
        }
        throw new PreparedProvisionFailure(WRONG_CLASS_IDENTITY,
                PreparedProvisionFailure.Declaration.of(provision.key(), provision.relationship()), null, missing);
    }
}
