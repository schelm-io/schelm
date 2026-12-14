// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.projection.CopyToDonorParameter;
import io.schelm.projection.Donor;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Reads a shared value into a typed top-level RenderScript local or an annotated Canvas donor.
 * Selected-entry dependencies are checked before any Script body runs and require a matching provider at an earlier
 * descriptor position. A Script local has no authored initializer: the compiler loads the original shared reference at
 * its declaration. Canvas construction resolves the same exact contract Class and name for its donor.
 */
@Donor
@CopyToDonorParameter
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.LOCAL_VARIABLE})
public @interface Requires {
    /** Sentinel selecting the default key derived from the exact contract type. */
    String DEFAULT_NAME = "<type-default>";

    /**
     * Selects the shared-value name.
     *
     * @return an explicit qualified name, or DEFAULT_NAME to derive the key from the contract type
     */
    String value() default DEFAULT_NAME;

    /**
     * Selects the exact shared contract Class, independently of a wider local or donor type.
     *
     * @return a contract assignable to the local or donor type, or Void.class to use that declared type
     */
    Class<?> type() default Void.class;
}
