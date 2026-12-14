// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.projection.CopyToDonorParameter;
import io.schelm.projection.Donor;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Resolves a Canvas donor from a named RenderScript Binding variable and checks assignability to the donor type.
 * The original reference is supplied when the Canvas is constructed at its local declaration.
 */
@Donor
@CopyToDonorParameter
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.PARAMETER})
public @interface FromBinding {
    /**
     * Selects the Binding variable supplying this donor.
     *
     * @return the exact variable name, for example model, environment or metadata
     */
    String value();
}
