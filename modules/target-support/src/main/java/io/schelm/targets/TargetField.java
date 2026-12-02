// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Descriptor generated from an explicitly selected original schema field. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface TargetField {
    String name();
    String operation();
    String presence();
    String schemaPath();
    FieldShape shape();
    Class<?> valueType();
    boolean nullable() default false;
    boolean required() default false;
    String itemOperation() default "";
}
