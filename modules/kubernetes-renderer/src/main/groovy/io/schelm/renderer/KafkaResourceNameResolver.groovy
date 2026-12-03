// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import groovy.transform.CompileStatic

import java.util.regex.Pattern

/** Resolves platform names and reads the topic names prepared by the Domain. */
@CompileStatic
final class KafkaResourceNameResolver {
    private static final Pattern KUBERNETES_NAME = Pattern.compile(
        '[a-z0-9](?:[-a-z0-9.]*[a-z0-9])?'
    )
    private static final Pattern UNRESOLVED_PLACEHOLDER = Pattern.compile('\\{[^}]+}')

    private KafkaResourceNameResolver() {}

    static String topicName(
        String logicalName,
        Map<String, String> resolvedTopicNames
    ) {
        requireText(resolvedTopicNames[logicalName], "resolved topic name for '$logicalName'")
    }

    static String topicResourceName(
        String logicalName,
        String resolvedTopicName,
        KafkaRenderContext context
    ) {
        String explicitName = context.topicResourceNames[logicalName]
        if (explicitName != null) {
            return requireKubernetesName(
                explicitName,
                "explicit Kubernetes resource name for '$logicalName'"
            )
        }
        if (isKubernetesName(resolvedTopicName)) {
            return resolvedTopicName
        }
        String normalized = resolvedTopicName
            .replaceAll('([a-z0-9])([A-Z])', '$1-$2')
            .toLowerCase(Locale.ROOT)
            .replaceAll('[^a-z0-9.-]+', '-')
            .replaceAll('^[^a-z0-9]+|[^a-z0-9]+$', '')
        if (isKubernetesName(normalized)) {
            return normalized
        }
        throw new IllegalArgumentException(
            "Kafka topic '$resolvedTopicName' cannot be converted to a valid Kubernetes resource name; " +
                "provide topicResourceNames['$logicalName'] explicitly"
        )
    }

    static String userName(String namingPattern, KafkaRenderContext context) {
        if (context.userName != null) {
            return requireKubernetesName(context.userName, 'explicit Kafka user name')
        }
        if (namingPattern == null || namingPattern.isBlank()) {
            throw new IllegalArgumentException(
                'Kafka user needs an explicit name because the selected Kafka has no userNaming pattern'
            )
        }
        String result = expand(namingPattern, [
            application: context.applicationId,
            environment: context.environmentName
        ], 'resolved Kafka user name')
        requireKubernetesName(result, 'resolved Kafka user name')
    }

    static String consumerGroupName(
        String namingPattern,
        String resolvedUserName,
        KafkaRenderContext context
    ) {
        if (context.consumerGroupName != null) {
            return requireText(context.consumerGroupName, 'explicit Kafka consumer group name')
        }
        String pattern = namingPattern == null || namingPattern.isBlank()
            ? '{user}-cg'
            : namingPattern
        expand(pattern, [
            application: context.applicationId,
            environment: context.environmentName,
            user: resolvedUserName
        ], 'resolved Kafka consumer group name')
    }

    private static String expand(
        String namingPattern,
        Map<String, String> values,
        String field
    ) {
        String resolved = namingPattern
        values.each { String key, String value ->
            resolved = resolved.replace("{$key}", value)
        }
        if (UNRESOLVED_PLACEHOLDER.matcher(resolved).find()) {
            throw new IllegalArgumentException(
                "Unsupported placeholder in naming pattern '$namingPattern'"
            )
        }
        requireText(resolved, field)
    }

    private static boolean isKubernetesName(String value) {
        value != null && value.length() <= 253 && KUBERNETES_NAME.matcher(value).matches()
    }

    private static String requireKubernetesName(String value, String field) {
        requireText(value, field)
        if (!isKubernetesName(value)) {
            throw new IllegalArgumentException("$field must be a valid Kubernetes resource name")
        }
        value
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("$field must not be blank")
        }
        value
    }
}
