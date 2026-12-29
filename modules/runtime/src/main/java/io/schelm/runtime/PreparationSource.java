// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import com.blackbuild.klum.ast.DSL;
import com.blackbuild.klum.ast.FieldType;
import com.blackbuild.klum.ast.runtime.generated.GeneratedInput;
import io.schelm.binding.BindingNames;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;

/** The declared Application root or one ordinary owned Schema member. */
record PreparationSource(Class<?> type, Field field, Method getter) {
    static PreparationSource admit(Class<?> application, String member) throws ClassNotFoundException {
        if (member == null) return new PreparationSource(application, null, null);
        var failure = new PreparationInputFailure(PreparationInputFailure.Site.SOURCE, member,
                "expected a directly owned Schema member of " + application.getName());
        Method getter = BindingNames.propertyGetter(application, member);
        Field field = field(application, member);
        if (field == null || getter == null || getter.getReturnType() != field.getType()
                || !Modifier.isPublic(getter.getDeclaringClass().getModifiers())
                || Modifier.isStatic(field.getModifiers()) || field.isSynthetic() || !field.getType().isAnnotationPresent(DSL.class))
            throw failure;
        var klumField = field.getAnnotation(com.blackbuild.klum.ast.Field.class);
        if (klumField != null && klumField.value() != FieldType.DEFAULT) throw failure;

        Class<?> builder = Class.forName(application.getName() + "_DSL$Builder", false, application.getClassLoader());
        if (!java.util.Objects.equals(builder.getProtectionDomain().getCodeSource(), application.getProtectionDomain().getCodeSource()))
            throw failure;
        var methods = Arrays.stream(builder.getMethods()).toList();
        boolean ordinaryProperty = methods.stream().map(method -> method.getAnnotation(GeneratedInput.Field.class))
                .anyMatch(shape -> shape != null && shape.value().equals(member) && !shape.ignored() && !shape.rawData()
                        && shape.converterCount() == 0 && shape.alternativeCount() == 0);
        boolean ownedObject = methods.stream().map(method -> method.getAnnotation(GeneratedInput.Selection.class))
                .anyMatch(selection -> selection != null && selection.field().equals(member) && selection.role().equals("OWNED_OBJECT"));
        if (!ordinaryProperty || !ownedObject || !field.trySetAccessible()) throw failure;
        return new PreparationSource(field.getType(), field, getter);
    }

    String member() { return field == null ? null : field.getName(); }

    Object read(Object application) {
        return read(application, false);
    }

    Object read(Object application, boolean allowMissing) {
        Object value = application;
        if (getter != null) {
            try {
                value = getter.invoke(application);
                if (field.get(application) != value) throw invalid("getter did not return the original owned Model");
            } catch (InvocationTargetException failure) {
                throw unreadable("could not read owned Model", failure);
            } catch (IllegalAccessException failure) {
                throw invalid("could not read owned Model");
            }
        }
        if (value == null && allowMissing) return null;
        if (value == null) throw invalid("completed Model is missing");
        if (!type.isInstance(value)) throw invalid("expected completed Model of type " + type.getName());
        return value;
    }

    IllegalArgumentException invalid(String reason) {
        return new PreparationInputFailure(PreparationInputFailure.Site.SOURCE, member() == null ? "<root>" : member(), reason);
    }

    IllegalArgumentException unreadable(String reason, InvocationTargetException failure) {
        if (failure.getCause() instanceof VirtualMachineError fatal) throw fatal;
        if (failure.getCause() instanceof ThreadDeath fatal) throw fatal;
        return invalid(reason);
    }

    private static Field field(Class<?> owner, String name) {
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
            for (var field : type.getDeclaredFields())
                if (field.getName().equals(name)) return field;
        }
        return null;
    }
}
