// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.*
import io.schelm.projection.*
import io.schelm.renderer.KafkaRenderContext
import io.schelm.renderer.StrimziKafkaUser
import io.schelm.renderer.StrimziKafkaUserProjection

@Canvas
final class KafkaView implements KafkaRenderInputs {
    @Donor Kafka domain
    @Donor KafkaFacts facts
    @Donor Environment environment
    @Donor KafkaRenderContext context

    @From({ domain.topics }) Map<String, KafkaTopic> topics
    @From({ facts }) @Wrap(members = ['getBootstrapServers']) private KafkaFacts service
    @From({ KafkaNames.resolve(domain, environment, facts, context.applicationId) })
    Map<String, String> names

    @Role(Role.Type.CONTRIBUTED) KafkaTopics managedTopics
    @Role(Role.Type.CONTRIBUTED) StrimziKafkaUser user

    @Contribute
    private void prepareService() {
        managedTopics = SupplierKafkaProjection.prepareManagedTopics(domain, facts, names, context)
        user = StrimziKafkaUserProjection.from(domain, facts, names, context)
    }
}
