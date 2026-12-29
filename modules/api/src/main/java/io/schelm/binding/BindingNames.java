// SPDX-License-Identifier: Apache-2.0
package io.schelm.binding;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.regex.Pattern;

/** Omitted binding annotation members. */
public final class BindingNames {
    public static final String DEFAULT_NAME = "<type-default>";
    public static final String NO_SELECTOR = "<no-selector>";
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]{0,127}");

    private BindingNames() {}

    /** Find a single public instance JavaBean getter on the declared receiver type. */
    public static Method propertyGetter(Class<?> owner, String property) {
        if (!IDENTIFIER.matcher(property).matches()) return null;
        String base = Character.toUpperCase(property.charAt(0)) + property.substring(1);
        // Keep the property name case-sensitive, including JavaBeans acronyms.
        String beanName = base.length() > 1 && Character.isUpperCase(base.charAt(0))
                && Character.isUpperCase(base.charAt(1)) ? base : Character.toLowerCase(base.charAt(0)) + base.substring(1);
        if (!beanName.equals(property)) return null;
        String getterName = "get" + base;
        var candidates = Arrays.stream(owner.getMethods())
                .filter(method -> method.getName().equals(getterName) && method.getParameterCount() == 0
                        && !method.isBridge() && !method.isSynthetic())
                .toList();
        if (candidates.size() != 1 || Modifier.isStatic(candidates.getFirst().getModifiers())) return null;
        return candidates.getFirst();
    }
}
