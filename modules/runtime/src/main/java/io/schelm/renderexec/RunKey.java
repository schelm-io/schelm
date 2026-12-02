// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import java.util.regex.Pattern;

/** A qualified name and exact runtime class for an explicitly shared value. */
public record RunKey<T>(String name, Class<T> type) {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*(/[A-Za-z0-9][A-Za-z0-9._-]*)+");

    static String problem(RunKey<?> key) {
        if (key == null || key.name() == null || !NAME.matcher(key.name()).matches())
            return "Expected a qualified key name";
        if (key.type() == null || key.type().isPrimitive())
            return "Expected a reference class";
        return null;
    }
}
