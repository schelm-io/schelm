// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import io.schelm.api.Kafka
import io.schelm.api.KafkaCredentialManagement
import io.schelm.api.KafkaNames
import io.schelm.api.KafkaFacts
import io.schelm.api.KafkaTopic
import io.schelm.api.KafkaTopicAccess
import io.schelm.api.KafkaTopicPattern
import groovy.transform.CompileStatic

/** Platform adapter from one completed Kafka Domain to one Strimzi client identity. */
@CompileStatic
final class StrimziKafkaUserProjection {
    private static final String AUTHENTICATION_TYPE = 'scram-sha-512'

    private StrimziKafkaUserProjection() {}

    static StrimziKafkaUser from(
        String resourceName,
        String clusterName,
        Collection<StrimziKafkaAcl> acls = [],
        Map<String, String> labels = [:],
        Map<String, String> annotations = [:],
        String passwordSecretName = null,
        String passwordSecretKey = null
    ) {
        new StrimziKafkaUser(
            resourceName,
            clusterName,
            AUTHENTICATION_TYPE,
            normalizeAcls(acls),
            labels,
            annotations,
            passwordSecretName,
            passwordSecretKey
        )
    }

    /**
     * Projects one SCRAM user for one completed Kafka Domain.
     * Topic direction determines ACLs; Operations determines names and
     * whether Strimzi creates the password or references an existing Secret.
     */
    static StrimziKafkaUser from(
        Kafka kafka,
        KafkaFacts facts,
        Map<String, String> topicNames,
        KafkaRenderContext context
    ) {
        if (kafka == null) {
            throw new IllegalArgumentException('kafka must not be null')
        }
        if (facts == null) {
            throw new IllegalArgumentException('Kafka Domain must be bound to KafkaFacts before rendering')
        }
        String clusterName = requireText(facts.clusterName, 'KafkaFacts.clusterName')
        String userName = KafkaResourceNameResolver.userName(facts.userNaming, context)
        KafkaNames.validateResolvedTopics(kafka, topicNames)

        List<StrimziKafkaAcl> acls = []
        boolean consumes = false
        for (Map.Entry<String, KafkaTopic> entry : kafka.topics.entrySet()) {
            String topicName = KafkaResourceNameResolver.topicName(
                entry.key,
                topicNames
            )
            KafkaTopic topic = entry.value
            if (topic.effectiveAccess == null) {
                throw new IllegalArgumentException(
                    "Kafka topic '${entry.key}' needs an explicit access policy before user ACLs can be rendered"
                )
            }
            List<String> operations
            switch (topic.effectiveAccess) {
                case KafkaTopicAccess.READ: operations = ['Read', 'Describe']; consumes = true; break
                case KafkaTopicAccess.WRITE: operations = ['Write', 'Describe']; break
                case KafkaTopicAccess.READ_WRITE: operations = ['Read', 'Write', 'Describe']; consumes = true; break
                default: throw new IllegalArgumentException("Unsupported Kafka topic access '${topic.effectiveAccess}'")
            }
            if (topic.pattern == null) {
                throw new IllegalArgumentException(
                    "Kafka topic '${entry.key}' needs a pattern before user ACLs can be rendered"
                )
            }
            String pattern = topic.pattern == KafkaTopicPattern.PREFIX ? 'prefix' : 'literal'
            acls.add(new StrimziKafkaAcl('topic', topicName, operations, pattern))
        }
        if (consumes) {
            String groupName = KafkaResourceNameResolver.consumerGroupName(
                facts.consumerGroupNaming,
                userName,
                context
            )
            acls.add(new StrimziKafkaAcl('group', groupName, ['Read']))
        }

        Map<String, String> passwordSecret = resolvePasswordSecret(
            facts.credentialManagement,
            context
        )
        from(
            userName,
            clusterName,
            acls,
            context.labels,
            context.annotations,
            passwordSecret.name,
            passwordSecret.key
        )
    }

    /** Union only identical resolved resources for this one client; no prefix subsumption. */
    private static List<StrimziKafkaAcl> normalizeAcls(Collection<StrimziKafkaAcl> acls) {
        Map<List<String>, Set<String>> operations = [:]
        for (StrimziKafkaAcl acl : acls) {
            List<String> identity = [acl.resourceType, acl.resourceName, acl.patternType, acl.host]
            if (!operations.containsKey(identity)) operations[identity] = new LinkedHashSet<String>()
            operations[identity].addAll(acl.operations)
        }
        List<StrimziKafkaAcl> result = []
        for (Map.Entry<List<String>, Set<String>> entry : operations.entrySet()) {
            List<String> identity = entry.key
            result.add(new StrimziKafkaAcl(identity[0], identity[1], entry.value, identity[2], identity[3]))
        }
        result
    }

    private static Map<String, String> resolvePasswordSecret(
        KafkaCredentialManagement management,
        KafkaRenderContext context
    ) {
        if (management == null) {
            throw new IllegalArgumentException('KafkaFacts.credentialManagement is required for user rendering')
        }
        switch (management) {
            case KafkaCredentialManagement.PLATFORM_GENERATED:
                if (context.credentialSecretName != null || context.credentialSecretKey != null) {
                    throw new IllegalArgumentException(
                        'A password Secret cannot be configured for platform-generated credentials'
                    )
                }
                return [:]
            case KafkaCredentialManagement.OPERATOR_PROVIDED:
                return [
                    name: requireText(context.credentialSecretName, 'credentialSecretName'),
                    key: requireText(context.credentialSecretKey, 'credentialSecretKey')
                ]
            default:
                throw new IllegalArgumentException("Unsupported credential management '$management'")
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("$field must not be blank")
        }
        value
    }
}
