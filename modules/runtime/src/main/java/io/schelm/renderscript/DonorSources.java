// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Explicit container for repeated donor mappings on one @Project local. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.LOCAL_VARIABLE)
public @interface DonorSources {
    DonorSource[] value();
}
