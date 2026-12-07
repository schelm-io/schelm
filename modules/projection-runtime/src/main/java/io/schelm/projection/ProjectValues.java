// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection;

import com.blackbuild.klum.cast.KlumCastValidated;
import com.blackbuild.klum.cast.checks.ClassNeedsAnnotation;
import com.blackbuild.klum.cast.checks.ForbiddenModifiers;
import com.blackbuild.klum.cast.checks.NeedsType;
import com.blackbuild.klum.cast.checks.NotTogetherWith;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;

@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.FIELD)
@KlumCastValidated
@ClassNeedsAnnotation(Projection.class)
@ForbiddenModifiers(Modifier.STATIC)
@NeedsType({List.class, Map.class})
@NotTogetherWith({Donor.class, Take.class, Project.class, Forward.class, HookSlot.class})
public @interface ProjectValues {
    Class<?> value();
    Class<?> each() default Project.Unset.class;
}
