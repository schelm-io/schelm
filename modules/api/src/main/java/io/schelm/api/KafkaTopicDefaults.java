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
 * Supplies default values for one concrete {@code KafkaTopic} field.
 * The annotation belongs on an application schema field so different uses of
 * the same semantic topic subtype can choose different policy.
 */
@DefaultValues
@PropagateAnnotation(AutoCreate.class)
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface KafkaTopicDefaults {
    int partitions();
}
