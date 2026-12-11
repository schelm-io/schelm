// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.projection.CopyToDonorParameter;
import io.schelm.projection.Donor;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Reads a shared value into a RenderScript local or a Canvas donor. */
@Donor
@CopyToDonorParameter
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.LOCAL_VARIABLE})
public @interface Requires {
    String DEFAULT_NAME = "<type-default>";

    String value() default DEFAULT_NAME;
    Class<?> type() default Void.class;
}
