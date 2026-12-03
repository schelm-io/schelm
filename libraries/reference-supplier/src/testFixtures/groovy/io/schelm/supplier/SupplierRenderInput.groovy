// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Validate
import io.schelm.renderer.StrimziKafkaTopic
import io.schelm.renderer.StrimziKafkaUser

/** Test-only candidate: derived input for this Supplier's ConfigMap/Strimzi renderer, never an Operations Model. */
@DSL
class SupplierRenderInput {
    /** ConfigMap identity already resolved by the Application producer. */
    @Validate({ it != null && !it.isBlank() })
    String configMapName

    /** Projection-owned entries; explicitly empty is valid, missing is invalid. */
    @Validate(value = { it != null }, message = 'Supplier ConfigMap requires configEntries (empty is allowed)')
    Map<String, String> configEntries = null

    /** An explicit output decision is required, including false; there is no implicit default. */
    @Required('Supplier projection must explicitly enable or disable Kafka output')
    Boolean kafkaEnabled

    /** Borrowed immutable resolved values, not owned Klum children. Empty is valid when enabled. */
    List<StrimziKafkaTopic> topics = null
    StrimziKafkaUser user

    @Validate void renderingContract() {
        assert !kafkaEnabled || (topics != null && user != null) :
            'Enabled Supplier Kafka output requires resolved topics and user'
    }
}
