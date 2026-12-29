// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.binding.BindingNames;
import io.schelm.binding.ProvisionDeclarations;
import io.schelm.binding.Requires;
import io.schelm.projection.Donor;
import groovy.lang.Binding;
import io.schelm.projection.CanvasConstructor;
import io.schelm.renderexec.RunKey;
import io.schelm.renderexec.RunValues;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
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
        var declared = type.getDeclaredConstructors();
        if (declared.length != 1 || !Modifier.isPublic(declared[0].getModifiers())
                || declared[0].getParameterCount() == 0 || !declared[0].isAnnotationPresent(CanvasConstructor.class)) {
            throw new IllegalArgumentException(type.getName()
                    + " requires one public @CanvasConstructor with donors and no other declared constructors");
        }
        constructor = declared[0];
        var ordered = new ArrayList<Input>();
        var mapped = new HashSet<Field>();
        for (var parameter : constructor.getParameters()) {
            if (parameter.isAnnotationPresent(Requires.class))
                throw new IllegalArgumentException(type.getName() + " must declare @Requires on its Canvas donor field");
            Field field;
            try {
                field = type.getDeclaredField(parameter.getName());
            } catch (NoSuchFieldException failure) {
                throw new IllegalArgumentException(type.getName() + " requires retained Canvas donor parameter names");
            }
            if (!parameter.isNamePresent() || field.getType() != parameter.getType()
                    || Modifier.isStatic(field.getModifiers()) || !mapped.add(field)
                    || !(field.isAnnotationPresent(Donor.class) || field.isAnnotationPresent(FromBinding.class))) {
                throw new IllegalArgumentException(type.getName() + " has an invalid Canvas donor field mapping");
            }
            var binding = field.getAnnotation(FromBinding.class);
            var requires = field.getAnnotation(Requires.class);
            if ((binding == null) == (requires == null)) {
                throw new IllegalArgumentException(type.getName() + " donor argument " + (ordered.size() + 1)
                        + " requires exactly one @FromBinding or @Requires");
            }
            var donorType = parameter.getType();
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
        for (var field : type.getDeclaredFields()) {
            if ((field.isAnnotationPresent(Requires.class) || field.isAnnotationPresent(FromBinding.class)
                    || field.isAnnotationPresent(Donor.class)) && !mapped.contains(field))
                throw new IllegalArgumentException(type.getName() + " has an unmapped Canvas donor field: " + field.getName());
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
