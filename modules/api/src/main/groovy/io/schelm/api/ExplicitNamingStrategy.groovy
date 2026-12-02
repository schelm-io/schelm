// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Validate

/** Assigns physical names to the logical topics of one Kafka Domain. */
@DSL
class ExplicitNamingStrategy extends NamingStrategy {
    /** Mapping from logical Cluster keys to exact physical Kafka topic names. */
    Map<String, String> names

    /** Exact Package application IDs; these override the shared logical-name fallback. */
    Map<String, ApplicationTopicNames> applications

    @Validate
    void configuredNames() {
        assert !names.isEmpty() || !applications.isEmpty(): 'Explicit topic naming needs names or applications'
        ApplicationTopicNames.requireNames(names)
    }

    @Override
    String nameFor(
        Environment environment,
        KafkaFacts facts,
        KafkaTopic topic,
        String applicationId,
        String logicalName
    ) {
        String name = applications[applicationId]?.names?.get(logicalName) ?: names[logicalName]
        if (name == null) {
            Set<String> configured = new TreeSet<>(names.keySet())
            if (applications[applicationId] != null) configured.addAll(applications[applicationId].names.keySet())
            throw new IllegalArgumentException(
                "No explicit Kafka topic name for application '$applicationId', topic '$logicalName' in Environment '${environment.name}'. " +
                    "Configured topics: ${configured.join(', ')}"
            )
        }
        name
    }
}
