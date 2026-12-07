// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection;

import com.blackbuild.klum.cast.KlumCastValidated;
import com.blackbuild.klum.cast.checks.ClassNeedsAnnotation;
import com.blackbuild.klum.cast.checks.ForbiddenModifiers;
import com.blackbuild.klum.cast.checks.NotTogetherWith;
import groovy.lang.Closure;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Modifier;

@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.FIELD)
@KlumCastValidated
@ClassNeedsAnnotation(Projection.class)
@ForbiddenModifiers(Modifier.STATIC)
@NotTogetherWith(Donor.class)
public @interface Project {
    Class<?> value() default Unset.class;
    boolean wholeCollection() default false;
    Class<?> with() default Closure.class;
    boolean values() default false;
    Class<?> each() default Unset.class;

    abstract class Unset extends Closure<Object> {
        private Unset() { super(null); }
    }
}
