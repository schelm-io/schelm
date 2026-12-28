// SPDX-License-Identifier: Apache-2.0
package io.schelm.consumer

import io.schelm.order.OrderRenderData
import io.schelm.targets.yaml.ManifestYaml
import groovy.transform.CompileStatic

/** Application-owned Spring configuration, reusable as a local file or ConfigMap data. */
@CompileStatic
final class OrderConfigEntriesProjection {
    private OrderConfigEntriesProjection() {}

    /**
     * Embeds the same application.yaml used by local application tests.
     * @param application checked Order render data
     * @return the ConfigMap data with one application.yaml entry
     */
    static Map<String, String> from(OrderRenderData application) {
        ['application.yaml': applicationYaml(application)]
    }

    /**
     * Renders completed Order inputs as one Spring Boot configuration document.
     * The caller may write these exact bytes to a local file or mount them from a ConfigMap.
     * @param application checked Order render data
     * @return application.yaml text, including its terminal line feed
     */
    static String applicationYaml(OrderRenderData application) {
        def messaging = application.messaging
        Map<String, String> topicNames = messaging.names
        ManifestYaml.dump([
            spring: [kafka: ['bootstrap-servers': messaging.bootstrapServers]],
            order: [
                'application-version': application.version,
                environment: application.environmentName,
                'reservation-timeout': application.config.reservationTimeout.toString(),
                'maximum-order-size': application.config.maximumOrderSize,
                database: [host: application.database.host, port: application.database.port],
                messaging: [
                    'order-topic': [name: topicNames['orderTopic'], partitions: messaging.topics['orderTopic'].partitions],
                    'result-topic': [name: topicNames['resultTopic'], partitions: messaging.topics['resultTopic'].partitions],
                    'cancellation-topic': [name: topicNames['cancellationTopic'], partitions: messaging.topics['cancellationTopic'].partitions]
                ]
            ]
        ])
    }
}
