// SPDX-License-Identifier: Apache-2.0
package com.blackbuild.klum.cli;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Overrides the derived CLI syntax for a Schema input. The Schema owns
 * semantic validation and source eligibility.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD})
public @interface CliSyntax {
    /** @return whether to suppress the ordinary CLI binding */
    boolean hidden() default false;

    /** @return whether to disable the derived short alias on an implicit option */
    boolean noShortAlias() default false;

    /** @return option spellings including their dashes, empty for positional fields */
    String[] options() default {};

    /**
     * A positional {@code List<String>} occupies this index and all following ones.
     * @return zero-based starting index, or {@code -1} for an option
     */
    int position() default -1;
}
