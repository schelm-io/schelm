// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import groovy.lang.Binding;
import io.schelm.projection.CanvasConstructor;
import io.schelm.renderexec.RunKey;
import io.schelm.renderexec.RunValues;
import io.schelm.renderscript.RenderScript.DonorMapping;
import io.schelm.renderscript.RenderScript.ProjectedSite;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/** The ordered input contract of a Canvas declared by a RenderScript. */
final class ProjectionInputs {
    private record Input(String donor, Class<?> type, String variable, RunKey<?> key) {
        Object fromBinding(Binding binding, ProjectedSite site) {
            Object value = binding.hasVariable(variable) ? binding.getVariable(variable) : null;
            if (!type.isInstance(value)) {
                throw problem(site, donor + ": Expected Binding variable '" + variable + "' of type " + type.getName());
            }
            return value;
        }
    }

    private final ProjectedSite site;
    private final Constructor<?> constructor;
    private final List<Input> inputs;

    ProjectionInputs(ProjectedSite site) {
        this.site = site;
        var declared = site.type().getDeclaredConstructors();
        if (declared.length != 1 || !Modifier.isPublic(declared[0].getModifiers())
                || declared[0].getParameterCount() == 0 || !declared[0].isAnnotationPresent(CanvasConstructor.class)) {
            throw problem(site, "requires one public @CanvasConstructor with donors and no other declared constructors");
        }
        constructor = declared[0];
        var ordered = new ArrayList<Input>();
        var parameters = constructor.getParameters();
        var mappings = mappedDonors(site, parameters);
        boolean mapped = !mappings.isEmpty();
        for (var parameter : parameters) {
            String name = mapped ? parameter.getName() : null;
            String donor = mapped ? "donor '" + name + "'" : "donor argument " + (ordered.size() + 1);
            ordered.add(effectiveInput(site, parameter, donor, mappings.get(name)));
        }
        inputs = List.copyOf(ordered);
    }

    private static LinkedHashMap<String, DonorMapping> mappedDonors(ProjectedSite site, Parameter[] parameters) {
        var mappings = new LinkedHashMap<String, DonorMapping>();
        if (site.mappings().isEmpty()) return mappings;
        var names = new HashSet<String>();
        for (var parameter : parameters) {
            if (!parameter.isNamePresent() || parameter.getName().isBlank()) {
                throw problem(site, "@DonorSource requires JVM MethodParameters for every Canvas donor "
                    + "(enable compiler parameter names). Requested donors: "
                    + site.mappings().stream().map(DonorMapping::donor).toList());
            }
            if (!names.add(parameter.getName()))
                throw problem(site, "ambiguous Canvas donor name '" + parameter.getName() + "'");
        }
        for (var mapping : site.mappings()) {
            String donor = mapping.donor();
            if (!names.contains(donor)) {
                String source = mapping.binding() != null ? "Binding '" + mapping.binding() + "'" : "Shared '" + mapping.shared() + "'";
                throw problem(site, "unknown Canvas donor '" + donor + "' mapped to " + source);
            }
            mappings.put(donor, mapping);
        }
        return mappings;
    }

    private static Input effectiveInput(ProjectedSite site, Parameter parameter, String donor, DonorMapping mapping) {
        var binding = parameter.getAnnotation(FromBinding.class);
        var requires = parameter.getAnnotation(Requires.class);
        if ((binding != null && requires != null) || (mapping == null && binding == null && requires == null))
            throw problem(site, donor + " requires exactly one @FromBinding or @Requires"
                + (binding == null ? " when it has no explicit mapping" : " (conflicting declared sources)"));

        var donorType = parameter.getType();
        if (mapping != null) {
            return mapping.binding() != null ? new Input(donor, donorType, mapping.binding(), null)
                : sharedInput(site, donor, donorType, mapping.shared(), mapping.type());
        }
        if (binding != null) {
            if (binding.value().isBlank()) throw problem(site, donor + " requires a nonempty Binding variable name");
            return new Input(donor, donorType, binding.value(), null);
        }
        return sharedInput(site, donor, donorType, requires.value(), requires.type());
    }

    private static Input sharedInput(ProjectedSite site, String donor, Class<?> donorType, String name, Class<?> type) {
        var contract = type == Void.class ? donorType : type;
        if (contract.isPrimitive() || !donorType.isAssignableFrom(contract)) {
            throw problem(site, donor + " of type " + donorType.getName() + " cannot accept shared contract "
                + contract.getName() + " from Shared '" + name + "'");
        }
        if (!Requires.DEFAULT_NAME.equals(name) && !RunKey.isQualifiedName(name))
            throw problem(site, donor + ": Expected a qualified key name for Shared '" + name + "'");
        var key = Requires.DEFAULT_NAME.equals(name) ? RunKey.forType(contract) : new RunKey<>(name, contract);
        return new Input(donor, donorType, null, key);
    }

    private static IllegalArgumentException problem(ProjectedSite site, String detail) {
        return new IllegalArgumentException(site.description() + ": " + detail);
    }

    void declare(Binding binding, Set<RunKey<?>> requires) {
        for (var input : inputs) {
            if (input.key() == null) input.fromBinding(binding, site);
            else requires.add(input.key());
        }
    }

    void addRequirementContexts(RunKey<?> key, List<String> contexts) {
        for (var input : inputs) {
            if (key.equals(input.key())) contexts.add(site.description() + " " + input.donor() + " from Shared '" + key.name() + "'");
        }
    }

    Object construct(Binding binding, RunValues shared) throws Throwable {
        var arguments = new Object[inputs.size()];
        for (int i = 0; i < arguments.length; i++) {
            var input = inputs.get(i);
            arguments[i] = input.key() == null ? input.fromBinding(binding, site) : shared.require(input.key());
        }
        try {
            return constructor.newInstance(arguments);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }
}
