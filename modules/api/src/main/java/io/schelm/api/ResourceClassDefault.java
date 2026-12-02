// SPDX-License-Identifier: Apache-2.0
package io.schelm.api;

import com.blackbuild.klum.ast.PropagateAnnotation;
import com.blackbuild.klum.ast.layer3.AutoCreate;
import com.blackbuild.klum.ast.layer3.DefaultValues;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Supplies the {@link ResourceClass} default for one concrete Workload field
 * without introducing an application-specific Workload subtype.
 */
@DefaultValues(valueTarget = "resourceClass")
@PropagateAnnotation(AutoCreate.class)
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface ResourceClassDefault {
    ResourceClass value();
}
