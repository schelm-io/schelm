// SPDX-License-Identifier: Apache-2.0
package io.schelm.binding;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Requests a single value under an exact advertised contract. */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.LOCAL_VARIABLE})
public @interface Requires {
    /** Explicit key. Omit to use the type default or a selector. */
    String value() default BindingNames.DEFAULT_NAME;

    /** Read one key from a declared JavaBean property of the selected preparation source Model. */
    String from() default BindingNames.NO_SELECTOR;

    /** Exact advertised contract. Omit to use the declared input type. */
    Class<?> type() default Void.class;
}
