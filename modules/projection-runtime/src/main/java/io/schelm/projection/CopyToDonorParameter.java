// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Opts an annotation on a donor field into runtime constructor parameter metadata. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.ANNOTATION_TYPE)
public @interface CopyToDonorParameter {}
