// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** A qualified name and exact runtime class for an explicitly shared value. */
public record RunKey<T>(String name, Class<T> type) {
    private static final Pattern NAME_SEGMENT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    /** Returns the conventional default shared key for this exact reference class. */
    public static <T> RunKey<T> forType(Class<T> type) {
        if (type.isPrimitive()) throw new IllegalArgumentException("Expected a reference class");
        return new RunKey<>(defaultName(type), type);
    }

    private static String defaultName(Class<?> type) {
        String name = "type/" + type.getName();
        if (!hasValidSegments(name)) {
            name = "type-bin/" + HexFormat.of().formatHex(type.getName().getBytes(StandardCharsets.UTF_8));
        }
        return name;
    }

    /** Returns whether the supplied name follows the shared-key grammar. */
    public static boolean isQualifiedName(String name) {
        return name != null && name.length() <= 256 && hasValidSegments(name);
    }

    private static boolean hasValidSegments(String name) {
        int separator = name.indexOf('/');

        // Match one segment at a time so depth does not consume regex stack space.
        var segment = NAME_SEGMENT.matcher(name);
        int start = 0;
        while (separator >= 0) {
            if (!segment.region(start, separator).matches()) return false;
            start = separator + 1;
            separator = name.indexOf('/', start);
        }
        return segment.region(start, name.length()).matches();
    }

    static String problem(RunKey<?> key) {
        if (key == null) return "Expected a qualified key name";
        if (key.type() == null || key.type().isPrimitive())
            return "Expected a reference class";
        if (!isQualifiedName(key.name()) && !defaultName(key.type()).equals(key.name()))
            return "Expected a qualified key name";
        return null;
    }
}
