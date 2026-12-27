// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Publishes a typed top-level local after its selected RenderScript completes successfully, including its finally
 * blocks. Initialize the local explicitly, or combine this annotation with a Canvas {@code @Project} declaration.
 * The reference is final and must be nonnull at publication; the object's type controls whether its contents are
 * mutable. Later selected entries receive the original reference through {@link Requires}.
 * On a prepared AppOp, a declared public instance method with no arguments can provide its result.
 * The host reads that method once after joint preparation succeeds.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.LOCAL_VARIABLE, ElementType.METHOD})
public @interface Provides {
    /**
     * Selects the shared-value name.
     *
     * @return an explicit qualified name, or {@link Requires#DEFAULT_NAME} to derive the key from the contract type
     */
    String value() default Requires.DEFAULT_NAME;

    /**
     * Selects the exact contract Class under which the value is published.
     *
     * @return a contract assignable from the local type, or Void.class to use the declared local type
     */
    Class<?> type() default Void.class;
}
