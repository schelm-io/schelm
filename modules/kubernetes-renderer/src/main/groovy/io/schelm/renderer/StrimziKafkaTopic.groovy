// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import groovy.transform.CompileStatic

/** Typed target for one Strimzi-managed Kafka topic with resolved names. */
@CompileStatic
final class StrimziKafkaTopic implements KubernetesResource {
    static final String API_VERSION = 'kafka.strimzi.io/v1'

    final String resourceName
    final String topicName
    final String clusterName
    final int partitions
    final Integer replicas
    final Map<String, Object> config
    final Map<String, String> labels
    final Map<String, String> annotations

    StrimziKafkaTopic(
        String resourceName,
        String topicName,
        String clusterName,
        int partitions,
        Integer replicas = null,
        Map<String, Object> config = [:],
        Map<String, String> labels = [:],
        Map<String, String> annotations = [:]
    ) {
        this.resourceName = requireText(resourceName, 'resourceName')
        this.topicName = requireText(topicName, 'topicName')
        this.clusterName = requireText(clusterName, 'clusterName')
        if (partitions < 1) {
            throw new IllegalArgumentException('partitions must be positive')
        }
        if (replicas != null && replicas < 1) {
            throw new IllegalArgumentException('replicas must be positive when supplied')
        }
        this.partitions = partitions
        this.replicas = replicas
        this.config = immutableCopy(config)
        this.labels = immutableStringCopy(labels)
        this.annotations = immutableStringCopy(annotations)
    }

    /** Resolved labels shared by direct target authoring and the current Worker serializer. */
    Map<String, String> getResourceLabels() {
        Map<String, String> result = new LinkedHashMap<>(labels)
        result['strimzi.io/cluster'] = clusterName
        Collections.unmodifiableMap(result)
    }

    @Override
    Map<String, Object> asDocument() {

        Map<String, Object> metadata = [
            name: resourceName,
            labels: getResourceLabels()
        ] as LinkedHashMap<String, Object>
        if (!annotations.isEmpty()) {
            metadata.annotations = annotations
        }

        Map<String, Object> spec = [
            topicName: topicName,
            partitions: partitions
        ] as LinkedHashMap<String, Object>
        if (replicas != null) {
            spec.replicas = replicas
        }
        if (!config.isEmpty()) {
            spec.config = config
        }

        [
            apiVersion: API_VERSION,
            kind: 'KafkaTopic',
            metadata: metadata,
            spec: spec
        ] as LinkedHashMap<String, Object>
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("$field must not be blank")
        }
        value
    }

    private static Map<String, Object> immutableCopy(Map<String, Object> source) {
        Collections.unmodifiableMap(new LinkedHashMap<>(source))
    }

    private static Map<String, String> immutableStringCopy(Map<String, String> source) {
        Collections.unmodifiableMap(new LinkedHashMap<>(source))
    }
}
