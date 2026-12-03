// SPDX-License-Identifier: Apache-2.0
package io.schelm.consumer

import io.schelm.order.OrderApplication
import io.schelm.order.OrderKafka
import groovy.transform.CompileStatic

/**
 * Maps a bound Order application directly to the configuration entries already
 * consumed by the unchanged application process.
 */
@CompileStatic
final class OrderConfigEntriesProjection {
    private OrderConfigEntriesProjection() {}

    static Map<String, String> from(OrderApplication application, Map<String, String> topicNames) {
        Map<String, OrderKafka> domains = application.getAllDomains(OrderKafka)
        if (domains.size() != 1) {
            throw new IllegalArgumentException("Order configuration requires exactly one OrderKafka Domain; found ${domains.keySet()}")
        }
        OrderKafka messaging = domains.values().iterator().next()
        [
            ORDER_APPLICATION_VERSION: application.version,
            ORDER_ENVIRONMENT: application.environment.name,
            ORDER_RESERVATION_TIMEOUT: application.config.reservationTimeout.toString(),
            ORDER_MAXIMUM_SIZE: application.config.maximumOrderSize.toString(),
            KAFKA_BOOTSTRAP_SERVERS: messaging.facts.bootstrapServers,
            KAFKA_ORDER_TOPIC: topicNames['orderTopic'],
            KAFKA_RESULT_TOPIC: topicNames['resultTopic'],
            KAFKA_CANCELLATION_TOPIC: topicNames['cancellationTopic'],
            KAFKA_ORDER_TOPIC_PARTITIONS: messaging.orderTopic.partitions.toString(),
            KAFKA_RESULT_TOPIC_PARTITIONS: messaging.resultTopic.partitions.toString(),
            KAFKA_CANCELLATION_TOPIC_PARTITIONS: messaging.cancellationTopic.partitions.toString(),
            DATABASE_HOST: application.database.facts.host,
            DATABASE_PORT: application.database.facts.port.toString()
        ]
    }
}
