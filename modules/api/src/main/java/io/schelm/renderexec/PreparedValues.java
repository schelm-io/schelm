// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** Checked initial Shared Values for one invocation. Values retain their original identities. */
public record PreparedValues(String packageId, String preparer, List<Value> values) {
    public record Value(RunKey<?> key, Object value, String relationship) {
        public Value {
            Objects.requireNonNull(relationship, "prepared relationship");
        }

        public static <T> Value of(RunKey<T> key, T value, String relationship) {
            return new Value(key, value, relationship);
        }
    }

    public PreparedValues {
        Objects.requireNonNull(packageId, "package id");
        Objects.requireNonNull(preparer, "preparer");
        values = List.copyOf(values);
        var names = new HashMap<String, String>();
        for (var value : values) {
            var key = value.key();
            var origin = packageId + " preparer " + preparer + " at " + value.relationship();
            String problem = RunKey.problem(key);
            if (problem != null) throw new IllegalArgumentException(origin + ": " + problem);
            if (!key.type().isInstance(value.value())) {
                throw new IllegalArgumentException(origin + ": prepared value '" + key.name()
                        + "' requires nonnull " + key.type().getName() + ", received "
                        + (value.value() == null ? "null" : value.value().getClass().getName()));
            }
            String previous = names.putIfAbsent(key.name(), value.relationship());
            if (previous != null) {
                throw new IllegalArgumentException(origin + ": duplicate prepared provider '" + key.name()
                        + "'; first declared at " + previous);
            }
        }
    }
}
