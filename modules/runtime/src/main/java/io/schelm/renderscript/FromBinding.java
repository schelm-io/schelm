// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.projection.CopyToDonorParameter;
import io.schelm.projection.Donor;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Resolves this Canvas donor from the named RenderScript Binding variable. */
@Donor
@CopyToDonorParameter
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.PARAMETER})
public @interface FromBinding {
    String value();
}
