// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.Builder
import com.blackbuild.klum.ast.DSL

/**
 * Facts known about a Kafka service supplied by Operations.
 * The type may later also contain capabilities and shared identity references.
 */
@DSL
class KafkaFacts extends MessagingFacts {
    /** Bootstrap endpoint visible to the deployed application. */
    String bootstrapServers

    /** Name of the Strimzi Kafka resource selected by topic and user targets. */
    String clusterName

    /** Environment-wide default replication factor for newly projected topics. */
    Integer topicReplicas

    /** Default topic-name strategy supplied by the selected Environment. */
    NamingStrategy topicNaming

    /** Selects template-based topic naming with literal placeholders. */
    @Builder.Method
    void templateTopicNaming(String pattern) {
        topicNaming = null
        topicNaming(TemplateNamingStrategy.Create) { template pattern }
    }

    /** Selects exact physical names indexed by logical topic field names. */
    @Builder.Method
    void explicitTopicNaming(Map<String, String> topicNames) {
        topicNaming = null
        topicNaming(ExplicitNamingStrategy.Create) { names topicNames }
    }

    /** Selects exact application-qualified names using the standard owned strategy. */
    @Builder.Method
    void applicationTopicNaming(Map<String, Map<String, String>> topicNames) {
        topicNaming = null
        topicNaming(ExplicitNamingStrategy.Create) {
            topicNames.each { String applicationId, Map<String, String> values ->
                application(applicationId) { names values }
            }
        }
    }

    /** Template for resolving application Kafka client identities. */
    String userNaming

    /** Template for resolving the consumer group used by this Kafka Domain. */
    String consumerGroupNaming

    /** Operator policy deciding who creates and owns the client credentials. */
    KafkaCredentialManagement credentialManagement
}
