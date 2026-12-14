// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a composed invocation Schema field as a shared CLI scope. The parser
 * inspects its type for grammar declarations, including options inherited by
 * subcommands. The containing Schema owns the field's Model lifecycle.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface CliScope {}
