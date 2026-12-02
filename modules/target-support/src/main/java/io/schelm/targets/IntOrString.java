// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets;

import java.util.Objects;

/** Immutable Kubernetes int32-or-string value. The wire value retains its actual scalar type. */
public final class IntOrString {
    private final Object value;

    private IntOrString(Object value) { this.value = value; }

    public static IntOrString of(Number value) {
        return new IntOrString(TargetValues.int32(Objects.requireNonNull(value, "value"), "IntOrString"));
    }

    public static IntOrString of(String value) {
        return new IntOrString(Objects.requireNonNull(value, "value"));
    }

    public Object value() { return value; }

    @Override public boolean equals(Object other) {
        return other instanceof IntOrString scalar && value.equals(scalar.value);
    }
    @Override public int hashCode() { return value.hashCode(); }
    @Override public String toString() { return value.toString(); }
}
