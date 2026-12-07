// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.Kafka
import io.schelm.api.KafkaFacts
import io.schelm.api.KafkaTopic
import io.schelm.api.PackageMetadata
import io.schelm.renderer.KafkaRenderContext
import io.schelm.renderer.KafkaTopicAdmission
import io.schelm.renderer.StrimziKafkaUser
import io.schelm.renderer.StrimziKafkaUserProjection
import io.schelm.renderexec.RunKey

/** One semantic name resolution for the independently selected Supplier entries. */
final class SupplierKafkaProjection {
    static final RunKey<StrimziKafkaUser> USER = new RunKey<>('standard-supplier/kafka-user', StrimziKafkaUser)

    static KafkaRenderInputs resolve(PackageMetadata metadata, Environment environment, Application application) {
        if (!application.environment.is(environment)) throw new IllegalArgumentException('Application must use the selected Environment')
        Map<String, Kafka> domains = application.getAllDomains(Kafka)
        if (domains.size() != 1) throw new IllegalArgumentException("Supplier rendering requires exactly one Kafka Domain; found ${domains.keySet()}")
        Kafka kafka = domains.values().first()
        new KafkaRenderInputs(kafka, kafka.resolveTopicNames(environment, metadata.id), KafkaRenderContext.from(metadata.id, environment))
    }

    static KafkaTopics topics(KafkaRenderInputs inputs) {
        new KafkaTopicBatch(KafkaTopicAdmission.map(inputs.domain, inputs.names, inputs.context,
            SupplierKafkaProjection.&topic))
    }

    static StrimziKafkaUser user(KafkaRenderInputs inputs) {
        StrimziKafkaUserProjection.from(inputs.domain, inputs.names, inputs.context)
    }

    private static KafkaTopicView topic(String resourceName, String topicName, KafkaTopic topic, KafkaFacts facts,
                                      KafkaRenderContext context) {
        def view = new ManagedKafkaTopic(topic, facts, context, new ResolvedKafkaTopicNames(resourceName, topicName))
        view.validateRenderInputs()
        view
    }
}
