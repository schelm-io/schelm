// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.Builder
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Validate
import com.blackbuild.klum.ast.layer3.Cluster
import com.blackbuild.klum.ast.layer3.LinkTo
import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import jakarta.validation.constraints.Min

/**
 * Messaging Domain whose concrete schema fields declare application topics.
 */
@DSL
abstract class Kafka extends Domain {
    /** Concrete Kafka service selected from the bound Environment. */
    @Required
    @Field(FieldType.LINK)
    KafkaFacts facts

    /**
     * Domain-specific naming override or the exact default strategy from Facts.
     * OPTIONAL_LINK permits local composition and reuse of an existing strategy;
     * LinkTo supplies the fallback only when the relationship is unconfigured.
     */
    @Field(FieldType.OPTIONAL_LINK)
    @LinkTo(provider = { facts }, field = 'topicNaming')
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

    /** Resolves each topic once before configuration and resource projection. */
    Map<String, String> resolveTopicNames(Environment environment, String applicationId) {
        if (topicNaming == null) {
            throw new IllegalArgumentException(
                "Kafka Domain in Environment '${environment.name}' needs a topicNaming strategy " +
                    'on the Domain or its bound KafkaFacts'
            )
        }
        Map<String, String> resolved = [:]
        topics.each { String logicalName, KafkaTopic topic ->
            String name = topicNaming.nameFor(environment, facts, topic, applicationId, logicalName)
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException(
                    "Naming strategy returned a blank name for topic '$logicalName' " +
                        "in Environment '${environment.name}'"
                )
            }
            resolved[logicalName] = name
        }
        validateResolvedTopics(resolved)
        Collections.unmodifiableMap(resolved)
    }

    /** One Domain/service only: no cross-Domain management or client aggregation. */
    void validateResolvedTopics(Map<String, String> names) {
        Map<String, List<String>> literals = [:].withDefault { [] }
        topics.each { String key, KafkaTopic topic ->
            if (names[key] == null || names[key].isBlank()) {
                throw new IllegalArgumentException("Missing resolved Kafka topic name for '$key'")
            }
            if (topic.pattern == KafkaTopicPattern.LITERAL) literals[names[key]].add(key)
        }
        literals.each { String name, List<String> keys ->
            List<KafkaTopic> managed = []
            keys.each { String key ->
                KafkaTopic topic = topics[key]
                if (topic.management == KafkaTopicManagement.MANAGED && !managed.any { it.is(topic) }) {
                    managed.add(topic)
                }
            }
            if (managed.size() > 1) {
                throw new IllegalArgumentException(
                    "Topics ${topicOrigins(keys)} resolve to the same Kafka topic name '$name' with competing managed declarations; " +
                        'managed configurations are not merged'
                )
            }
            Set<Integer> requirements = keys.collect { topics[it].partitions }.findAll { it != null } as Set<Integer>
            if (requirements.size() > 1) {
                throw new IllegalArgumentException(
                    "Topics ${topicOrigins(keys)} have incompatible partition requirements for Kafka topic '$name': $requirements"
                )
            }
        }
    }

    private List<String> topicOrigins(List<String> keys) {
        keys.collect { String key ->
            def source = KlumObjectSupport.of(topics[key])
            "'$key' (Model ${source.modelPath}, construction ${source.constructionPath})".toString()
        }
    }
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
