// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import groovy.transform.CompileStatic
import groovy.transform.PackageScope
import io.schelm.api.KafkaFacts
import io.schelm.api.KafkaTopic
import io.schelm.projection.Canvas
import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.renderer.KafkaRenderContext
import io.schelm.renderer.StrimziKafkaTopic

/** Maps the Model and render context of one admitted Kafka topic to target values. */
@Canvas
@CompileStatic
@PackageScope
final class ManagedKafkaTopic {
    @Donor KafkaTopic topic
    @Donor KafkaFacts facts
    @Donor KafkaRenderContext context

    @From({ facts.clusterName }) String clusterName
    @From({ topic.partitions }) Integer partitions
    @From({ facts.topicReplicas }) Integer replicas
    @From({ context.labels }) Map<String, String> labels
    @From({ context.annotations }) Map<String, String> annotations

    static StrimziKafkaTopic create(String resourceName, String topicName, KafkaTopic topic, KafkaFacts facts,
                                    KafkaRenderContext context) {
        ManagedKafkaTopic values = new ManagedKafkaTopic(topic, facts, context)
        new StrimziKafkaTopic(resourceName, topicName, values.clusterName, values.partitions, values.replicas,
            [:], values.labels, values.annotations)
    }
}
