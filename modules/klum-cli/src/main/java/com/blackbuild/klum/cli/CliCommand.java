// SPDX-License-Identifier: Apache-2.0
package com.blackbuild.klum.cli;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Declares a command on a direct, admitted invocation Schema field of a concrete request type. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface CliCommand {
    /** @return additional argv spellings for this field's canonical Struct name */
    String[] aliases() default {};
}
