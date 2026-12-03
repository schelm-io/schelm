// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.PropagateAnnotation
import com.blackbuild.klum.ast.layer3.AutoCreate
import com.blackbuild.klum.ast.layer3.AutoLink
import com.blackbuild.klum.ast.runtime.LifecycleParticipant
import groovy.lang.Closure

import java.lang.annotation.Documented
import java.lang.annotation.ElementType
import java.lang.annotation.Retention
import java.lang.annotation.RetentionPolicy
import java.lang.annotation.Target
import java.util.Collections

/**
 * Maps Environment Facts to relationship methods on the Domain declared by
 * the annotated Application field.
 *
 * <p>Without an explicit mapping, the Environment Fact name defaults to the
 * annotated field name and the Domain relationship method defaults to
 * {@code facts}. For example, {@code @FactBinding OrderKafka messaging}
 * resolves to {@code [messaging: 'facts']}.</p>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
@PropagateAnnotation(AutoCreate)
@LifecycleParticipant.Mutator(phase = AutoLink, handler = FactBindingHandler)
@interface FactBinding {
    /**
     * Optional map from Environment Fact names to Domain relationship method
     * names. The Closure must contain a map literal and require no delegate.
     * Omit it for the conventional field-name-to-{@code facts} mapping.
     */
    Class<? extends Closure<Map<String, String>>> value() default Default.class

    /** Marker Closure used to distinguish the conventional default mapping. */
    class Default extends Closure<Map<String, String>> {
        Default(Object owner, Object thisObject) {
            super(owner, thisObject)
        }

        @SuppressWarnings('unused')
        Map<String, String> doCall() {
            Collections.emptyMap()
        }
    }
}
