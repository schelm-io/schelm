// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import groovy.transform.CompileStatic
import io.schelm.api.Environment
import io.schelm.api.KafkaDeploymentInput

/**
 * Operations-owned deployment input used while rendering one Kafka Domain.
 * Explicit deployment names override the Environment-wide naming patterns.
 */
@CompileStatic
final class KafkaRenderContext {
    final String applicationId
    final String environmentName
    final Map<String, String> topicResourceNames
    final String userName
    final String consumerGroupName
    final String credentialSecretName
    final String credentialSecretKey
    final Map<String, String> labels
    final Map<String, String> annotations

    KafkaRenderContext(
        String applicationId,
        String environmentName,
        Map<String, String> topicResourceNames = [:],
        String userName = null,
        String consumerGroupName = null,
        String credentialSecretName = null,
        String credentialSecretKey = null,
        Map<String, String> labels = [:],
        Map<String, String> annotations = [:]
    ) {
        this.applicationId = requireText(applicationId, 'applicationId')
        this.environmentName = requireText(environmentName, 'environmentName')
        this.topicResourceNames = immutableCopy(topicResourceNames)
        this.userName = userName
        this.consumerGroupName = consumerGroupName
        this.credentialSecretName = credentialSecretName
        this.credentialSecretKey = credentialSecretKey
        this.labels = immutableCopy(labels)
        this.annotations = immutableCopy(annotations)
    }

    static KafkaRenderContext from(String applicationId, Environment environment) {
        KafkaDeploymentInput input = environment.kafkaDeployments[applicationId]
        new KafkaRenderContext(applicationId, environment.name,
            input?.topicResourceNames ?: [:], input?.userName, input?.consumerGroupName,
            input?.credentialSecret?.name, input?.credentialSecret?.key,
            input?.labels ?: [:], input?.annotations ?: [:])
    }

    private static Map<String, String> immutableCopy(Map<String, String> source) {
        Collections.unmodifiableMap(new LinkedHashMap<>(source))
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("$field must not be blank")
        }
        value
    }
}
