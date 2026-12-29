// SPDX-License-Identifier: Apache-2.0
package io.schelm.binding;

import com.blackbuild.klum.ast.FieldType;
import com.blackbuild.klum.ast.runtime.generated.GeneratedInput;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;

/** The ordinary generated Model property path supported by optional evidence reads. */
public final class AuthoredModelProperty {
    private AuthoredModelProperty() {}

    public static boolean matches(Class<?> owner, Method getter) {
        if (getter == null || !getter.getName().startsWith("get") || getter.getName().length() <= 3) return false;
        String member = java.beans.Introspector.decapitalize(getter.getName().substring(3));
        if (!getter.equals(BindingNames.propertyGetter(owner, member))) return false;
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
            try {
                var field = type.getDeclaredField(member);
                var role = field.getAnnotation(com.blackbuild.klum.ast.Field.class);
                if (field.getType() != getter.getReturnType() || Modifier.isStatic(field.getModifiers())
                        || field.isSynthetic() || (role != null && role.value() != FieldType.DEFAULT))
                    return false;
                break;
            } catch (NoSuchFieldException absent) {
                if (type.getSuperclass() == null) return false;
            }
        }
        try {
            var builder = Class.forName(owner.getName() + "_DSL$Builder", false, owner.getClassLoader());
            if (!java.util.Objects.equals(builder.getProtectionDomain().getCodeSource(), owner.getProtectionDomain().getCodeSource()))
                return false;
            return Arrays.stream(builder.getMethods()).map(method -> method.getAnnotation(GeneratedInput.Field.class))
                    .anyMatch(field -> field != null && field.value().equals(member) && !field.ignored() && !field.rawData()
                            && field.converterCount() == 0 && field.alternativeCount() == 0);
        } catch (ClassNotFoundException absent) {
            return false;
        }
    }
}
