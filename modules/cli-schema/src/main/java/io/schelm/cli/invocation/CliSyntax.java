// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Exposes a scalar Schema field as one CLI argument. Declare either option
 * aliases or a positional index. The Schema owns semantic validation.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface CliSyntax {
    /** @return option spellings including their dashes, empty for positional fields */
    String[] options() default {};

    /** @return zero-based positional index, or {@code -1} for an option */
    int position() default -1;
}
