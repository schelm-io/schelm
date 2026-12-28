// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.DomainProvider
import io.schelm.api.FactBindings
import io.schelm.api.Environment
import io.schelm.api.Kafka
import io.schelm.api.KafkaFacts
import io.schelm.api.KafkaTopic
import io.schelm.api.PackageMetadata
import io.schelm.renderer.KafkaRenderContext
import io.schelm.renderer.KafkaTopicAdmission

/** One semantic name resolution for the independently selected Supplier entries. */
final class SupplierKafkaProjection {

    static KafkaServicesData prepareServices(PackageMetadata metadata, Environment environment,
                                             DomainProvider source, FactBindings bindings) {
        new KafkaServicesView(source, prepare(metadata, environment, source, bindings))
    }

    static KafkaRenderInputs prepare(PackageMetadata metadata, Environment environment,
                                     DomainProvider source, FactBindings bindings) {
        Map<String, Kafka> domains = source.getAllDomains(Kafka)
        if (domains.size() != 1) throw new IllegalArgumentException("Supplier rendering requires exactly one Kafka Domain; found ${domains.keySet()}")
        def entry = domains.entrySet().first()
        KafkaFacts facts = bindings.require('messaging', entry.key, entry.value, KafkaFacts, 'messaging')
        new KafkaView(entry.value, facts, environment, KafkaRenderContext.from(metadata.id, environment))
    }

    static KafkaTopics prepareManagedTopics(Kafka domain, KafkaFacts facts, Map<String, String> names,
                                             KafkaRenderContext context) {
        new KafkaTopicBatch(KafkaTopicAdmission.map(domain, facts, names, context, SupplierKafkaProjection.&topic))
    }

    private static KafkaTopicView topic(String resourceName, String topicName, KafkaTopic topic, KafkaFacts facts,
                                      KafkaRenderContext context) {
        def view = new ManagedKafkaTopic(topic, facts, context, new ResolvedKafkaTopicNames(resourceName, topicName))
        view.validateRenderInputs()
        view
    }
}
