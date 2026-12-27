// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.Builder
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Validate
import com.blackbuild.klum.ast.layer3.Cluster
import jakarta.validation.constraints.Min

/**
 * Messaging Domain whose concrete schema fields declare application topics.
 */
@DSL
abstract class Kafka extends Domain {
    /** Optional Application-local naming override. The deployment fallback is resolved after pairing. */
    @Field(FieldType.OPTIONAL_LINK)
    NamingStrategy topicNaming

    /** Overrides the Environment default with a literal topic-name template. */
    @Builder.Method
    void templateTopicNaming(String pattern) {
        topicNaming = null
        topicNaming(TemplateNamingStrategy.Create) { template pattern }
    }

    /** Overrides the Environment default with exact names for logical topics. */
    @Builder.Method
    void explicitTopicNaming(Map<String, String> topicNames) {
        topicNaming = null
        topicNaming(ExplicitNamingStrategy.Create) { names topicNames }
    }

    /** Layer 3 view over the concrete {@link KafkaTopic} fields. */
    @Cluster(includeNulls = false)
    Map<String, KafkaTopic> getTopics() { [:] }
}

/**
 * Base contract for a logical Kafka topic.
 * Topic names, brokers, users, ACLs, and Kubernetes resources are resolved
 * later and are deliberately absent from this source model.
 */
@DSL
abstract class KafkaTopic {
    /** Deployment manages this concrete Topic by default; Suppliers may expose an override. */
    @Required
    KafkaTopicManagement management = KafkaTopicManagement.MANAGED

    /** Prefix selectors are external references and never create KafkaTopic resources. */
    @Required
    KafkaTopicPattern pattern = KafkaTopicPattern.LITERAL

    /** Explicit client access; convenience subtypes supply and enforce their fixed direction. */
    KafkaTopicAccess access

    /** Required for managed Topics; optional exact-reference requirement for external Topics. */
    @Min(value = 1L, message = 'partitions must be positive')
    Integer partitions

    protected KafkaTopicAccess fixedAccess() { null }

    /** Semantic direction, including the fixed contract inherited by Supplier subtypes. */
    KafkaTopicAccess getEffectiveAccess() { access ?: fixedAccess() }

    @Validate
    void topicContract() {
        assert management != KafkaTopicManagement.MANAGED || pattern == KafkaTopicPattern.LITERAL :
            'managed Kafka topics require LITERAL pattern; PREFIX selectors must be EXTERNAL'
        assert management != KafkaTopicManagement.MANAGED || partitions != null :
            'managed Kafka topics require partitions'
        assert pattern != KafkaTopicPattern.PREFIX || partitions == null :
            'PREFIX selectors cannot declare partitions'
        assert access == null || fixedAccess() == null || access == fixedAccess() :
            "${getClass().simpleName} requires ${fixedAccess()} access; use GenericTopic for another explicit direction"
    }
}

/** A topic to which the application produces but from which it does not consume. */
@DSL
class WriteOnlyTopic extends KafkaTopic {
    @Override protected KafkaTopicAccess fixedAccess() { KafkaTopicAccess.WRITE }
}

/** A topic from which the application consumes but to which it does not produce. */
@DSL
class ReadOnlyTopic extends KafkaTopic {
    @Override protected KafkaTopicAccess fixedAccess() { KafkaTopicAccess.READ }
}

/** A topic the application both reads and writes. */
@DSL
class ReadWriteTopic extends KafkaTopic {
    @Override protected KafkaTopicAccess fixedAccess() { KafkaTopicAccess.READ_WRITE }
}

/** A topic whose access behavior is intentionally not fixed by its subtype. */
@DSL
class GenericTopic extends KafkaTopic {}
