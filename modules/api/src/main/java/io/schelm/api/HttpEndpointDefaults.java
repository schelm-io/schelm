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
 * Supplies defaults for one concrete HttpEndpoint field without imposing
 * them on every endpoint subtype or application.
 */
@DefaultValues
@PropagateAnnotation(AutoCreate.class)
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface HttpEndpointDefaults {
    int port();
}
