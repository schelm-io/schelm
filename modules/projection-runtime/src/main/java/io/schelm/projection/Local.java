// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection;

import com.blackbuild.klum.cast.KlumCastValidated;
import com.blackbuild.klum.cast.checks.ClassNeedsAnnotation;
import com.blackbuild.klum.cast.checks.NotTogetherWith;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Leaves the field under ordinary Groovy authoring, even on a Canvas with a default donor. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.FIELD)
@KlumCastValidated
@ClassNeedsAnnotation(Canvas.class)
@NotTogetherWith({Donor.class, From.class, Project.class, Wrap.class, HookSlot.class,
        Take.class, Forward.class, ProjectValues.class})
public @interface Local {}
