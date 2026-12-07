// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection;

import com.blackbuild.klum.cast.KlumCastValidated;
import com.blackbuild.klum.cast.checks.ClassNeedsAnnotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.METHOD)
@KlumCastValidated
@ClassNeedsAnnotation(Projection.class)
public @interface Initialize {}
