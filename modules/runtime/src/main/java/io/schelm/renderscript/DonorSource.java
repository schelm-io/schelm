// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Overrides one named Canvas donor at a top-level RenderScript @Project local. */
@Repeatable(DonorSources.class)
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.LOCAL_VARIABLE)
public @interface DonorSource {
    /** The authored donor field name, as emitted in the constructor parameter metadata. */
    String donor();
    /** The qualified Shared key or {@link Requires#DEFAULT_NAME}. */
    String shared() default "";
    /** The exact Binding variable name. */
    String binding() default "";
    /** The Shared contract class. The default uses the donor parameter type. */
    Class<?> type() default Void.class;
}
