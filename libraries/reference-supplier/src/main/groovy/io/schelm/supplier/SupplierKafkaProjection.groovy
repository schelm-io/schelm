// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.*
import io.schelm.renderer.*

/** Reusable Supplier-owned semantic Fact resolution. Applications own their config-entry mapping. */
final class SupplierKafkaProjection {
    static Map resolve(PackageMetadata metadata, Environment environment, Application application) {
        if (!application.environment.is(environment)) throw new IllegalArgumentException('Application must use the selected Environment')
        Map<String, Kafka> domains = application.getAllDomains(Kafka)
        if (domains.size() != 1) throw new IllegalArgumentException("Supplier rendering requires exactly one Kafka Domain; found ${domains.keySet()}")
        Kafka kafka = domains.values().first()
        Map<String, String> names = kafka.resolveTopicNames(environment, metadata.id)
        KafkaRenderContext context = KafkaRenderContext.from(metadata.id, environment)
        List<StrimziKafkaTopic> topics = StrimziKafkaTopicProjection.from(kafka, names, context,
            ManagedKafkaTopic.&create)
        [names: names, topics: topics, user: StrimziKafkaUserProjection.from(kafka, names, context)]
    }
}
