// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** A qualified name and exact runtime class for an explicitly shared value. */
public record RunKey<T>(String name, Class<T> type) {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*(/[A-Za-z0-9][A-Za-z0-9._-]*)+");

    /** Returns the conventional default shared key for this exact reference class. */
    public static <T> RunKey<T> forType(Class<T> type) {
        if (type.isPrimitive()) throw new IllegalArgumentException("Expected a reference class");
        String name = "type/" + type.getName();
        if (!isQualifiedName(name)) {
            name = "type-bin/" + HexFormat.of().formatHex(type.getName().getBytes(StandardCharsets.UTF_8));
        }
        return new RunKey<>(name, type);
    }

    /** Returns whether the supplied name follows the shared-key grammar. */
    public static boolean isQualifiedName(String name) {
        return name != null && NAME.matcher(name).matches();
    }

    static String problem(RunKey<?> key) {
        if (key == null || !isQualifiedName(key.name()))
            return "Expected a qualified key name";
        if (key.type() == null || key.type().isPrimitive())
            return "Expected a reference class";
        return null;
    }
}
