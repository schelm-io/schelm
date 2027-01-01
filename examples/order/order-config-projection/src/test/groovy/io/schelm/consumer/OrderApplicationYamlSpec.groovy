// SPDX-License-Identifier: Apache-2.0
package io.schelm.consumer

import io.schelm.ops.OpsEnvironment
import io.schelm.order.OrderApplication
import io.schelm.order.OrderPreparer
import io.schelm.order.OrderPackage
import io.schelm.order.OrderPreparedView
import io.schelm.order.OrderSettings
import groovy.yaml.YamlSlurper
import spock.lang.Specification
import spock.lang.TempDir

import java.time.Duration

class OrderApplicationYamlSpec extends Specification {
    @TempDir File directory
    private static final Map<String, String> TOPICS = [orderTopic: 'orders', resultTopic: 'results', cancellationTopic: 'cancellations']

    def 'Order maps completed #stage inputs to typed Spring and application settings'() {
        given:
        def application = application(stage)
        def facts = application.database

        when:
        def config = new YamlSlurper().parseText(OrderConfigEntriesProjection.applicationYaml(application))

        then:
        config.spring.kafka['bootstrap-servers'] == "kafka-$stage:9093"
        config.order.environment == stage
        config.order['application-version'] == '1.4.2'
        config.order['reservation-timeout'] == 'PT30S'
        config.order['maximum-order-size'] == 100
        config.order['maximum-order-size'] instanceof Integer
        config.order.database == [host: "postgres-$stage", port: 5432]
        config.order.messaging['order-topic'] == [name: 'orders', partitions: 8]
        config.order.messaging['result-topic'] == [name: 'results', partitions: 4]
        config.order.messaging['cancellation-topic'] == [name: 'cancellations', partitions: 2]
        application.database.is(facts)
        application.config.reservationTimeout == Duration.ofSeconds(30)

        where:
        stage << ['test', 'prod']
    }

    def 'a local application.yaml and ConfigMap data use the same exact document'() {
        given:
        def application = application('test')
        def file = new File(directory, 'application.yaml')

        when:
        file.setText(OrderConfigEntriesProjection.applicationYaml(application), 'UTF-8')
        def data = OrderConfigEntriesProjection.from(application)

        then:
        data.keySet() == ['application.yaml'] as Set
        file.bytes == data['application.yaml'].getBytes('UTF-8')
        file.text.endsWith('\n')
        new YamlSlurper().parse(file).order.database.port == 5432
    }

    private static OrderPreparedView application(String stage) {
        Map<String, String> names = TOPICS
        def environment = OpsEnvironment.Create.With(stage) {
            messaging {
                bootstrapServers "kafka-$stage:9093"
                clusterName 'kafka'
                topicReplicas 1
                userNaming '{application}'
                consumerGroupNaming '{user}-cg'
                credentialManagement io.schelm.api.KafkaCredentialManagement.PLATFORM_GENERATED
                explicitTopicNaming names
            }
            database { host "postgres-$stage"; port 5432 }
            auditDatabase { host 'postgres-audit' }
        }
        def source = OrderApplication.Create.With {
            version '1.4.2'
            workload { replicas 2 }
            config { reservationTimeout Duration.ofSeconds(30); maximumOrderSize 100 }
        }
        new OrderPreparer().prepare(OrderPackage.METADATA, source, environment,
            io.schelm.api.FactBindings.forPackage(environment, OrderPackage.METADATA.id, null)
                .withViews(['': new OrderSettings(source, environment.database, environment.auditDatabase)]))
    }
}
