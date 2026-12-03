// SPDX-License-Identifier: Apache-2.0
package order.render

import io.schelm.api.*
import io.schelm.order.OrderApplication
import io.schelm.consumer.OrderConfigEntriesProjection
import io.schelm.renderer.*

/** Resolved business inputs for target authoring; no Kubernetes document Maps or source reconstruction. */
class OrderViews {
    boolean kafkaEnabled = true
    String configMapName
    Map<String, String> configEntries
    List<StrimziKafkaTopic> topics
    StrimziKafkaUser user

    static OrderViews from(PackageMetadata metadata, Environment environment, OrderApplication application) {
        Map kafka = io.schelm.supplier.SupplierKafkaProjection.resolve(metadata, environment, application)
        new OrderViews(configMapName: ConfigMapProjection.runtimeName(metadata.id),
            configEntries: OrderConfigEntriesProjection.from(application, kafka.names),
            topics: kafka.topics,
            user: kafka.user)
    }
}
