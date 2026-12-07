// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import groovy.transform.CompileStatic
import io.schelm.api.*
import io.schelm.order.OrderApplication
import io.schelm.consumer.OrderConfigEntriesProjection
import io.schelm.renderer.*
import io.schelm.supplier.SupplierKafkaProjection
import io.schelm.supplier.SupplierRenderInput

/** Compiled producer of the same Supplier input that Adhoc RenderScripts build directly. */
@CompileStatic
final class CompiledProjectionProducer {
    static SupplierRenderInput from(PackageMetadata metadata, Environment environment, OrderApplication application) {
        KafkaRenderInputs kafka = SupplierKafkaProjection.resolve(metadata, environment, application)
        String configName = ConfigMapProjection.runtimeName(metadata.id)
        List<KafkaTopicView> resolvedTopics = SupplierKafkaProjection.topics(kafka).rows
        StrimziKafkaUser resolvedUser = SupplierKafkaProjection.user(kafka)
        Map<String, String> names = kafka.names
        Map<String, String> entries = OrderConfigEntriesProjection.from(application, names)
        SupplierRenderInput.Create.With {
            configMapName configName
            configEntries = entries
            kafkaEnabled true
            topics = resolvedTopics
            user resolvedUser
        }
    }
}
