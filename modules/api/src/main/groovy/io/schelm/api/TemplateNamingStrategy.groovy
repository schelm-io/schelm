// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required

/** Resolves literal placeholders without executing template code. */
@DSL
class TemplateNamingStrategy extends NamingStrategy {
    /** Supported placeholders: application, environment, topic, cluster, partitions. */
    @Required
    String template

    @Override
    String nameFor(
        Environment environment,
        KafkaFacts facts,
        KafkaTopic topic,
        String applicationId,
        String logicalName
    ) {
        Map<String, String> values = [
            application: applicationId,
            environment: environment.name,
            topic: logicalName,
            cluster: facts.clusterName,
            partitions: topic.partitions?.toString()
        ]
        template.replaceAll('\\{([^{}]+)}') { String placeholder, String key ->
            if (!values.containsKey(key)) {
                throw new IllegalArgumentException(
                    "Unsupported placeholder '$placeholder' in topic naming template '$template'"
                )
            }
            String value = values[key]
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(
                    "Topic '$logicalName' in Environment '${environment.name}' has no value for '$placeholder'"
                )
            }
            value
        }
    }
}
