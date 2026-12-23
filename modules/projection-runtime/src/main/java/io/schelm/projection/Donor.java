// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection;

import org.codehaus.groovy.transform.GroovyASTTransformationClass;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a required Canvas constructor input or marks an annotation that implies one.
 * The generated constructor throws {@link IllegalArgumentException} for a null
 * reference donor before evaluating derived slots or running contributions.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.ANNOTATION_TYPE})
@GroovyASTTransformationClass("io.schelm.projection.compiler.DonorUseTransform")
public @interface Donor {
}
