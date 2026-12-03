// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL

/**
 * Configurable strategy for the physical name of one logical Kafka topic.
 * Strategies receive completed source models and must not mutate them.
 */
@DSL
abstract class NamingStrategy {
    /**
     * Resolves a name using the selected Environment, bound Kafka Facts, and
     * concrete Domain topic. The caller supplies Package identity and the
     * topic's logical Cluster key without requiring ownership traversal.
     */
    abstract String nameFor(
        Environment environment,
        KafkaFacts facts,
        KafkaTopic topic,
        String applicationId,
        String logicalName
    )
}
