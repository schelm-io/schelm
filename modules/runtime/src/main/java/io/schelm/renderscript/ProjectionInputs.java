// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.binding.BindingNames;
import io.schelm.binding.FromModel;
import io.schelm.binding.ProvisionDeclarations;
import io.schelm.binding.Requires;
import groovy.lang.Binding;
import io.schelm.renderexec.RunKey;
import io.schelm.renderexec.RunValues;
import io.schelm.runtime.CanvasDonors;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** The ordered input contract of a Canvas declared by a RenderScript. */
final class ProjectionInputs {
    private record Input(Class<?> type, String variable, RunKey<?> key) {
        Object fromBinding(Binding binding) {
            Object value = binding.hasVariable(variable) ? binding.getVariable(variable) : null;
            if (!type.isInstance(value)) {
                throw new IllegalArgumentException("Expected Binding variable '" + variable + "' of type " + type.getName());
            }
            return value;
        }
    }

    private final Constructor<?> constructor;
    private final List<Input> inputs;
    private final List<ProvisionDeclarations.Declaration> provisions;

    ProjectionInputs(Class<?> type) {
        var donors = CanvasDonors.admit(type, field -> field.isAnnotationPresent(FromBinding.class),
                field -> field.isAnnotationPresent(Requires.class) || field.isAnnotationPresent(FromModel.class));
        constructor = donors.constructor();
        for (var parameter : constructor.getParameters()) {
            if (parameter.isAnnotationPresent(Requires.class))
                throw new IllegalArgumentException(type.getName() + " must declare @Requires on its Canvas donor field");
            if (parameter.isAnnotationPresent(FromModel.class))
                throw new IllegalArgumentException(type.getName() + " @FromModel requires selected preparation");
        }
        var ordered = new ArrayList<Input>();
        for (var field : donors.fields()) {
            var binding = field.getAnnotation(FromBinding.class);
            var requires = field.getAnnotation(Requires.class);
            if ((binding == null) == (requires == null) || field.isAnnotationPresent(FromModel.class)) {
                throw new IllegalArgumentException(type.getName() + " donor argument " + (ordered.size() + 1)
                        + " requires exactly one @FromBinding or @Requires");
            }
            var donorType = field.getType();
            if (binding != null) {
                ordered.add(new Input(donorType, binding.value(), null));
            } else {
                if (!requires.from().equals(BindingNames.NO_SELECTOR))
                    throw new IllegalArgumentException(type.getName() + " Script Canvas donor requires a static key");
                var contract = requires.type() == Void.class ? donorType : requires.type();
                if (contract.isPrimitive() || !donorType.isAssignableFrom(contract)) {
                    throw new IllegalArgumentException(type.getName() + " donor argument " + (ordered.size() + 1)
                        + " of type " + donorType.getName() + " cannot accept shared contract " + contract.getName());
                }
                boolean defaultName = requires.value().equals(BindingNames.DEFAULT_NAME);
                if (!defaultName && !RunKey.isQualifiedName(requires.value()))
                    throw new IllegalArgumentException(type.getName() + " donor argument " + (ordered.size() + 1)
                            + " expected a qualified key name");
                var key = defaultName ? RunKey.forType(contract) : new RunKey<>(requires.value(), contract);
                ordered.add(new Input(donorType, null, key));
            }
        }
        inputs = List.copyOf(ordered);
        provisions = ProvisionDeclarations.getters(type);
        provisions.forEach(ProvisionDeclarations.Declaration::staticKey);
    }

    List<ProvisionDeclarations.Declaration> provisions() { return provisions; }

    void declare(Binding binding, Set<RunKey<?>> requires) {
        for (var input : inputs) {
            if (input.key() == null) input.fromBinding(binding);
            else requires.add(input.key());
        }
    }

    Object construct(Binding binding, RunValues shared) throws Throwable {
        var arguments = new Object[inputs.size()];
        for (int i = 0; i < arguments.length; i++) {
            var input = inputs.get(i);
            arguments[i] = input.key() == null ? input.fromBinding(binding) : shared.require(input.key());
        }
        try {
            return constructor.newInstance(arguments);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }
}
