// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import io.schelm.projection.CanvasConstructor;
import io.schelm.projection.Donor;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Predicate;

/** Compiled Canvas constructor ABI shared by the Engine's separate preparation and Script input policies. */
public record CanvasDonors(Constructor<?> constructor, List<Field> fields) {
    public static CanvasDonors admit(Class<?> type, Predicate<Field> additionalDonor, Predicate<Field> inputMarker) {
        var declared = type.getDeclaredConstructors();
        if (declared.length != 1 || !Modifier.isPublic(declared[0].getModifiers()) || declared[0].isSynthetic()
                || declared[0].getParameterCount() == 0 || !declared[0].isAnnotationPresent(CanvasConstructor.class)) {
            throw new IllegalArgumentException(type.getName()
                    + " requires one public @CanvasConstructor with donors and no other declared constructors");
        }
        var constructor = declared[0];
        var ordered = new ArrayList<Field>();
        var mapped = new HashSet<Field>();
        for (var parameter : constructor.getParameters()) {
            Field field;
            try {
                field = type.getDeclaredField(parameter.getName());
            } catch (NoSuchFieldException failure) {
                throw new IllegalArgumentException(type.getName() + " requires retained Canvas donor parameter names");
            }
            if (!parameter.isNamePresent() || field.getType() != parameter.getType() || Modifier.isStatic(field.getModifiers())
                    || !mapped.add(field) || !(field.isAnnotationPresent(Donor.class) || additionalDonor.test(field))) {
                throw new IllegalArgumentException(type.getName() + " has an invalid Canvas donor field mapping");
            }
            ordered.add(field);
        }
        for (var field : type.getDeclaredFields()) {
            if ((field.isAnnotationPresent(Donor.class) || additionalDonor.test(field) || inputMarker.test(field)) && !mapped.contains(field))
                throw new IllegalArgumentException(type.getName() + " has an unmapped Canvas donor field: " + field.getName());
        }
        return new CanvasDonors(constructor, List.copyOf(ordered));
    }
}
