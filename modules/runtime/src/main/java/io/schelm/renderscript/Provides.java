// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Publishes a selected RenderScript local after its body completes successfully. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.LOCAL_VARIABLE)
public @interface Provides {
    String value() default Requires.DEFAULT_NAME;
    Class<?> type() default Void.class;
}
