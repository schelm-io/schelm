// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.projection.CopyToDonorParameter;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Resolves this Canvas donor from a declared shared value of the parameter's exact class. */
@CopyToDonorParameter
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.PARAMETER})
public @interface Requires {
    String value() default "";
}
