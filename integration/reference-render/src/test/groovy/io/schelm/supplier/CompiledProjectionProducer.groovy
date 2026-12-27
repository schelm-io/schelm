// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import groovy.transform.CompileStatic
import io.schelm.api.*
import io.schelm.order.OrderRenderData
import io.schelm.consumer.OrderConfigEntriesProjection
import io.schelm.renderer.*
import io.schelm.supplier.SupplierKafkaProjection
import io.schelm.supplier.SupplierRenderInput

/** Compiled producer of the same Supplier input that Adhoc RenderScripts build directly. */
@CompileStatic
final class CompiledProjectionProducer {
    static SupplierRenderInput from(PackageMetadata metadata, OrderRenderData application) {
        KafkaRenderInputs kafka = application.messaging
        String configName = ConfigMapProjection.runtimeName(metadata.id)
        List<KafkaTopicView> resolvedTopics = kafka.managedTopics.rows
        StrimziKafkaUser resolvedUser = kafka.user
        Map<String, String> entries = OrderConfigEntriesProjection.from(application)
        SupplierRenderInput.Create.With {
            configMapName configName
            configEntries = entries
            kafkaEnabled true
            topics = resolvedTopics
            user resolvedUser
        }
    }
}
