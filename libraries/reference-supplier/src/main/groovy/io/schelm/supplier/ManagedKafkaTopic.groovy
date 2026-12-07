// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import groovy.transform.CompileStatic
import groovy.transform.PackageScope
import groovy.transform.TupleConstructor
import io.schelm.api.KafkaFacts
import io.schelm.api.KafkaTopic
import io.schelm.projection.Canvas
import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.renderer.KafkaRenderContext

/** Mechanical projection for one admitted row. */
@Canvas
@CompileStatic
@PackageScope
final class ManagedKafkaTopic implements KafkaTopicView {
    @Donor KafkaTopic topic
    @Donor KafkaFacts facts
    @Donor KafkaRenderContext context
    @Donor ResolvedKafkaTopicNames names

    @From({ names.resourceName }) String resourceName
    @From({ names.topicName }) String topicName
    @From({ facts.clusterName }) String clusterName
    @From({ topic.partitions }) Integer partitions
    @From({ facts.topicReplicas }) Integer replicas
    @From({ context.labels }) Map<String, String> labels
    @From({ context.annotations }) Map<String, String> annotations

    /** Validate the completed view before another row is admitted. */
    void validateRenderInputs() {
        requireText(resourceName, 'resourceName')
        requireText(topicName, 'topicName')
        requireText(clusterName, 'clusterName')
        if (partitions == null || partitions < 1) throw new IllegalArgumentException('partitions must be positive')
        if (replicas == null || replicas < 1) throw new IllegalArgumentException('replicas must be positive')
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("$field must not be blank")
    }
}

@CompileStatic
@PackageScope
@TupleConstructor
final class ResolvedKafkaTopicNames {
    final String resourceName
    final String topicName
}
