// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Includes a composed Schema field as an option bundle with its own help
 * section. Root bundles are shared by all subcommands.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface CliScope {
    /** @return heading of the bundle in terminal help */
    String value();
}
