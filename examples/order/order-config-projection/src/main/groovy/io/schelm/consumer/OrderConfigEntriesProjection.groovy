// SPDX-License-Identifier: Apache-2.0
package io.schelm.consumer

import io.schelm.order.OrderApplication
import io.schelm.order.OrderKafka
import io.schelm.targets.yaml.ManifestYaml
import groovy.transform.CompileStatic

/** Application-owned Spring configuration, reusable as a local file or ConfigMap data. */
@CompileStatic
final class OrderConfigEntriesProjection {
    private OrderConfigEntriesProjection() {}

    /**
     * Embeds the same application.yaml used by local application tests.
     * @param application completed, Environment-bound Order Model
     * @param topicNames physical names resolved by the selected Kafka Supplier
     * @return the ConfigMap data with one application.yaml entry
     */
    static Map<String, String> from(OrderApplication application, Map<String, String> topicNames) {
        ['application.yaml': applicationYaml(application, topicNames)]
    }

    /**
     * Renders completed Order inputs as one Spring Boot configuration document.
     * The caller may write these exact bytes to a local file or mount them from a ConfigMap.
     * @param application completed, Environment-bound Order Model
     * @param topicNames physical names resolved by the selected Kafka Supplier
     * @return application.yaml text, including its terminal line feed
     */
    static String applicationYaml(OrderApplication application, Map<String, String> topicNames) {
        Map<String, OrderKafka> domains = application.getAllDomains(OrderKafka)
        if (domains.size() != 1) {
            throw new IllegalArgumentException("Order configuration requires exactly one OrderKafka Domain; found ${domains.keySet()}")
        }
        OrderKafka messaging = domains.values().iterator().next()
        ManifestYaml.dump([
            spring: [kafka: ['bootstrap-servers': messaging.facts.bootstrapServers]],
            order: [
                'application-version': application.version,
                environment: application.environment.name,
                'reservation-timeout': application.config.reservationTimeout.toString(),
                'maximum-order-size': application.config.maximumOrderSize,
                database: [host: application.database.facts.host, port: application.database.facts.port],
                messaging: [
                    'order-topic': [name: topicNames['orderTopic'], partitions: messaging.orderTopic.partitions],
                    'result-topic': [name: topicNames['resultTopic'], partitions: messaging.resultTopic.partitions],
                    'cancellation-topic': [name: topicNames['cancellationTopic'], partitions: messaging.cancellationTopic.partitions]
                ]
            ]
        ])
    }
}
