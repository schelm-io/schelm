// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection;

import groovy.lang.Closure;
import groovy.transform.stc.ClosureParams;
import groovy.transform.stc.FirstParam;

/** Invokes a typed operation on one selected value. */
public final class ProjectionApply {
    private ProjectionApply() {}

    public static <T, R> R apply(T value, @ClosureParams(FirstParam.class) Closure<R> operation) {
        return operation.call(value);
    }

    public static <R> R applyTyped(Object value, Closure<R> operation) {
        return operation.call(value);
    }
}
