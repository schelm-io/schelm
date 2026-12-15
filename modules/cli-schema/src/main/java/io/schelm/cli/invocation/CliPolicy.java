// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Overrides the CLI conventions inherited from the parent command. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface CliPolicy {
    /** @return whether to expose eligible inputs without explicit syntax */
    CliSetting options() default CliSetting.INHERIT;

    /** @return whether to derive short aliases for implicit options */
    CliSetting shortAliases() default CliSetting.INHERIT;
}
