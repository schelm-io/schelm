// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.runtime.KlumObjectSupport

/** Joint topic naming against one exact original service Fact. */
final class KafkaNames {
    private KafkaNames() {}

    /** Resolves each topic once before configuration and resource projection. */
    static Map<String, String> resolve(Kafka domain, Environment environment, KafkaFacts facts,
                                       String applicationId) {
        NamingStrategy topicNaming = domain.topicNaming ?: facts.topicNaming
        if (topicNaming == null) {
            throw new IllegalArgumentException(
                "Kafka Domain in Environment '${environment.name}' needs a topicNaming strategy " +
                    'on the Domain or its bound KafkaFacts'
            )
        }
        Map<String, String> resolved = [:]
        domain.topics.each { String logicalName, KafkaTopic topic ->
            String name = topicNaming.nameFor(environment, facts, topic, applicationId, logicalName)
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException(
                    "Naming strategy returned a blank name for topic '$logicalName' " +
                        "in Environment '${environment.name}'"
                )
            }
            resolved[logicalName] = name
        }
        validateResolvedTopics(domain, resolved)
        Collections.unmodifiableMap(resolved)
    }

    /** One Domain/service only: no cross-Domain management or client aggregation. */
    static void validateResolvedTopics(Kafka domain, Map<String, String> names) {
        Map<String, KafkaTopic> topics = domain.topics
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
                    "Topics ${topicOrigins(topics, keys)} resolve to the same Kafka topic name '$name' with competing managed declarations; " +
                        'managed configurations are not merged'
                )
            }
            Set<Integer> requirements = keys.collect { topics[it].partitions }.findAll { it != null } as Set<Integer>
            if (requirements.size() > 1) {
                throw new IllegalArgumentException(
                    "Topics ${topicOrigins(topics, keys)} have incompatible partition requirements for Kafka topic '$name': $requirements"
                )
            }
        }
    }

    private static List<String> topicOrigins(Map<String, KafkaTopic> topics, List<String> keys) {
        keys.collect { String key ->
            def source = KlumObjectSupport.of(topics[key])
            "'$key' (Model ${source.modelPath}, construction ${source.constructionPath})".toString()
        }
    }
}
