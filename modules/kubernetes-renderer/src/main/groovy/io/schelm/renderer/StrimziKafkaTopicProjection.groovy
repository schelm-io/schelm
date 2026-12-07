// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import io.schelm.api.Kafka
import io.schelm.api.KafkaFacts
import io.schelm.api.KafkaTopic
import io.schelm.api.KafkaTopicManagement
import io.schelm.api.KafkaTopicPattern
import groovy.transform.CompileStatic

/** Platform entry point after ScHelm has resolved topic and resource names. */
@CompileStatic
final class StrimziKafkaTopicProjection {
    private StrimziKafkaTopicProjection() {}

    /** Constructs a target from one admitted row, with its original Model references. */
    @FunctionalInterface
    interface ManagedTopicFactory {
        StrimziKafkaTopic create(String resourceName, String topicName, KafkaTopic topic, KafkaFacts facts,
                                 KafkaRenderContext context)
    }

    static StrimziKafkaTopic from(
        String resourceName,
        String topicName,
        String clusterName,
        int partitions,
        Integer replicas = null,
        Map<String, Object> config = [:],
        Map<String, String> labels = [:],
        Map<String, String> annotations = [:]
    ) {
        new StrimziKafkaTopic(
            resourceName,
            topicName,
            clusterName,
            partitions,
            replicas,
            config,
            labels,
            annotations
        )
    }

    /**
     * Projects managed literal topics of one completed, Facts-bound Kafka Domain.
     * Physical names have already been resolved through the Domain strategy.
     */
    static List<StrimziKafkaTopic> from(
        Kafka kafka,
        Map<String, String> topicNames,
        KafkaRenderContext context,
        ManagedTopicFactory factory
    ) {
        if (kafka == null) {
            throw new IllegalArgumentException('kafka must not be null')
        }
        KafkaFacts facts = kafka.facts
        if (facts == null) {
            throw new IllegalArgumentException('Kafka Domain must be bound to KafkaFacts before rendering')
        }
        if (facts.clusterName == null || facts.clusterName.isBlank()) {
            throw new IllegalArgumentException('KafkaFacts.clusterName is required for Strimzi rendering')
        }
        kafka.validateResolvedTopics(topicNames)
        Set<String> unknownTopics = new LinkedHashSet<>(context.topicResourceNames.keySet())
        unknownTopics.removeAll(kafka.topics.keySet())
        if (!unknownTopics.isEmpty()) {
            throw new IllegalArgumentException(
                "Package '${context.applicationId}' in Environment '${context.environmentName}' " +
                    "has unknown topicResourceNames: ${unknownTopics.sort()}. " +
                    "Available topics: ${kafka.topics.keySet().sort()}"
            )
        }

        List<StrimziKafkaTopic> result = []
        Set<String> resourceNames = []
        Map<String, String> resourceByTopic = [:]
        for (Map.Entry<String, KafkaTopic> entry : kafka.topics.entrySet()) {
            String logicalName = entry.key
            KafkaTopic topic = entry.value
            if (topic.management == KafkaTopicManagement.EXTERNAL) continue
            if (topic.management != KafkaTopicManagement.MANAGED || topic.pattern != KafkaTopicPattern.LITERAL) {
                throw new IllegalArgumentException("Kafka topic '$logicalName' requires MANAGED/LITERAL or EXTERNAL management")
            }
            if (facts.topicReplicas == null || facts.topicReplicas < 1) {
                throw new IllegalArgumentException(
                    'KafkaFacts.topicReplicas must be positive for managed Strimzi topics'
                )
            }
            if (topic.partitions == null || topic.partitions < 1) {
                throw new IllegalArgumentException(
                    "Kafka topic '$logicalName' must have positive partitions before rendering"
                )
            }
            String topicName = KafkaResourceNameResolver.topicName(
                logicalName,
                topicNames
            )
            String resourceName = KafkaResourceNameResolver.topicResourceName(
                logicalName,
                topicName,
                context
            )
            // A linked alias must agree on the single desired-state resource identity.
            String previousResource = resourceByTopic.putIfAbsent(topicName, resourceName)
            if (previousResource != null) {
                if (previousResource != resourceName) {
                    throw new IllegalArgumentException(
                        "Aliases of Kafka topic '$topicName' resolve to different Kubernetes resources " +
                            "'$previousResource' and '$resourceName'; use one topicResourceNames identity"
                    )
                }
                continue
            }
            if (!resourceNames.add(resourceName)) {
                throw new IllegalArgumentException(
                    "Several Kafka topics resolve to Kubernetes resource name '$resourceName'; " +
                        'provide explicit topicResourceNames overrides'
                )
            }
            result.add(factory.create(resourceName, topicName, topic, facts, context))
        }
        Collections.unmodifiableList(result)
    }
}
