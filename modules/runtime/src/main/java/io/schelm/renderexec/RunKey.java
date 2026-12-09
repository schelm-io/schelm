// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** A qualified name and exact runtime class for an explicitly shared value. */
public record RunKey<T>(String name, Class<T> type) {
    // Slash starts the next segment, so giving back a matched segment cannot help.
    private static final Pattern QUALIFIED_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*(?:/[A-Za-z0-9][A-Za-z0-9._-]*)++");

    /** Returns the conventional default shared key for this exact reference class. */
    public static <T> RunKey<T> forType(Class<T> type) {
        if (type.isPrimitive()) throw new IllegalArgumentException("Expected a reference class");
        String name = "type/" + type.getName();
        if (!QUALIFIED_NAME.matcher(name).matches()) {
            name = "type-bin/" + HexFormat.of().formatHex(type.getName().getBytes(StandardCharsets.UTF_8));
        }
        return new RunKey<>(name, type);
    }

    static String problem(RunKey<?> key) {
        if (key == null || key.name() == null || !QUALIFIED_NAME.matcher(key.name()).matches())
            return "Expected a qualified key name";
        if (key.type() == null || key.type().isPrimitive())
            return "Expected a reference class";
        return null;
    }
}
