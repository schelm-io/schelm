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
        Map kafka = SupplierKafkaProjection.resolve(metadata, environment, application)
        String configName = ConfigMapProjection.runtimeName(metadata.id)
        Map<String, String> names = (Map<String, String>) kafka.get('names')
        Map<String, String> entries = OrderConfigEntriesProjection.from(application, names)
        List<StrimziKafkaTopic> resolvedTopics = (List<StrimziKafkaTopic>) kafka.get('topics')
        StrimziKafkaUser resolvedUser = (StrimziKafkaUser) kafka.get('user')
        SupplierRenderInput.Create.With {
            configMapName configName
            configEntries = entries
            kafkaEnabled true
            topics = resolvedTopics
            user resolvedUser
        }
    }
}
