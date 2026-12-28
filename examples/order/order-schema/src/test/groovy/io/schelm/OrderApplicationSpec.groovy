// SPDX-License-Identifier: Apache-2.0
package io.schelm

import io.schelm.api.*
import io.schelm.environment.*
import io.schelm.order.*
import com.blackbuild.klum.ast.runtime.validation.KlumValidationException
import spock.lang.Specification

import java.time.Duration

class OrderApplicationSpec extends Specification {
    def 'minimal OrderApplication keeps explicit config and auto-creates technical Domains'() {
        when:
        OrderApplication app = minimalApplication()

        then:
        app instanceof OrderApplication
        app.workload instanceof JvmWorkload
        app.config instanceof OrderConfig
        app.messaging instanceof OrderKafka
        app.database instanceof OrdersDatabase
        !app.hasProperty('environment')
        app.database.migration instanceof DdlAccess
        app.database.runtime instanceof DmlAccess
        app.api instanceof PublicApi
        app.api.port == 8080
        !OrderKafka.declaredFields*.name.contains('application')
        !OrderKafka.declaredMethods*.name.contains('bindFacts')
    }

    def 'Domains is a view of the same concrete objects rather than another containment level'() {
        given:
        OrderApplication app = minimalApplication()

        expect:
        app.domains.workload.is(app.workload)
        app.domains.config.is(app.config)
        app.domains.messaging.is(app.messaging)
        app.domains.database.is(app.database)
        app.domains.api.is(app.api)
        app.domains.size() == 5
    }

    def 'topic types retain effective direction and managed literal defaults'() {
        given:
        OrderApplication app = minimalApplication()

        expect:
        app.messaging.orderTopic instanceof WriteOnlyTopic
        app.messaging.resultTopic instanceof ReadOnlyTopic
        app.messaging.cancellationTopic instanceof WriteOnlyTopic
        app.messaging.orderTopic.effectiveAccess == KafkaTopicAccess.WRITE
        app.messaging.resultTopic.effectiveAccess == KafkaTopicAccess.READ
        app.messaging.cancellationTopic.effectiveAccess == KafkaTopicAccess.WRITE
        app.messaging.topics.values().every {
            it.management == KafkaTopicManagement.MANAGED && it.pattern == KafkaTopicPattern.LITERAL
        }
    }

    def 'topic defaults and supported partition envelope are applied by KlumAST lifecycle'() {
        expect:
        minimalApplication().messaging.orderTopic.partitions == 8
        minimalApplication().messaging.resultTopic.partitions == 4
        minimalApplication().messaging.cancellationTopic.partitions == 2

        when:
        OrderApplication.Create.With {
            version '1.4.2'
            workload { replicas 2 }
            config {
                reservationTimeout Duration.ofSeconds(30)
                maximumOrderSize 100
            }
            messaging {
                orderTopic { partitions 4 }
            }
        }

        then:
        KlumValidationException failure = thrown()
        failure.message.contains('partitions')
    }

    def 'cancellation topic permits the supported partition boundary #partitions'(int partitions) {
        when:
        OrderApplication app = OrderApplication.Create.With {
            version '1.4.2'
            workload { replicas 2 }
            config {
                reservationTimeout Duration.ofSeconds(30)
                maximumOrderSize 100
            }
            messaging { cancellationTopic { delegate.partitions partitions } }
        }

        then:
        app.messaging.cancellationTopic.partitions == partitions

        where:
        partitions << [1, 4]
    }

    def 'cancellation topic rejects unsupported partition count #partitions'(int partitions) {
        when:
        OrderApplication.Create.With {
            version '1.4.2'
            workload { replicas 2 }
            config {
                reservationTimeout Duration.ofSeconds(30)
                maximumOrderSize 100
            }
            messaging { cancellationTopic { delegate.partitions partitions } }
        }

        then:
        KlumValidationException error = thrown()
        error.message.contains('cancellationTopic')
        error.message.contains('partitions')

        where:
        partitions << [-1, 5]
    }

    def 'zero partitions receives the declared default under KlumAST Groovy Truth semantics'() {
        when:
        OrderApplication app = OrderApplication.Create.With {
            version '1.4.2'
            workload { replicas 2 }
            config {
                reservationTimeout Duration.ofSeconds(30)
                maximumOrderSize 100
            }
            messaging { cancellationTopic { partitions 0 } }
        }

        then:
        app.messaging.cancellationTopic.partitions == 2
    }

    def 'application configuration uses typed duration values'() {
        when:
        OrderApplication app = minimalApplication()

        then:
        app.config.reservationTimeout == Duration.ofSeconds(30)
        app.config.maximumOrderSize == 100
    }

    def 'missing required application configuration reports its model path'() {
        when:
        OrderApplication.Create.With {
            version '1.4.2'
            workload { replicas 2 }
            messaging { orderTopic {} }
        }

        then:
        KlumValidationException exception = thrown()
        exception.message.contains('config')
        !exception.message.contains('reservationTimeout')
        !exception.message.contains('maximumOrderSize')
    }

    def 'an explicit empty Order config still validates its required settings'() {
        when:
        OrderApplication.Create.With {
            version '1.4.2'
            workload { replicas 2 }
            config {}
        }

        then:
        KlumValidationException failure = thrown()
        failure.message.contains('config')
        failure.message.contains('reservationTimeout')
        failure.message.contains('maximumOrderSize')
    }

    def 'database access expresses DDL and DML intent without secret or Kubernetes concepts'() {
        when:
        OrderApplication app = minimalApplication()

        then:
        app.database.migration instanceof DdlAccess
        app.database.runtime instanceof DmlAccess
        !app.database.properties.keySet().any { it.toLowerCase().contains('secret') }
        !app.database.properties.keySet().any { it.toLowerCase().contains('kubernetes') }
    }

    def 'JvmWorkload selects a semantic resource class without resolved platform sizing'() {
        when:
        OrderApplication app = minimalApplication()

        then:
        app.workload.resourceClass == ResourceClass.MEDIUM
        !app.workload.properties.keySet().any { it in ['cpu', 'memory', 'javaOptions', 'jvmOptions'] }
    }

    def 'application templates complete independently and copy original intrinsic values'() {
        given:
        def template = OrderApplication.Create.Template.With {
            version '1.4.2'
            workload { replicas 2 }
            config { reservationTimeout Duration.ofSeconds(30); maximumOrderSize 100 }
        }

        when:
        OrderApplication app = OrderApplication.Template.With(template) { OrderApplication.Create.With {} }
        OrderApplication copy = OrderApplication.Create.With { copyFrom app }

        then:
        app.version == '1.4.2'
        app.config.reservationTimeout == Duration.ofSeconds(30)
        app.messaging.orderTopic.partitions == 8
        !copy.messaging.is(app.messaging)
        !copy.workload.is(app.workload)
        copy.workload.replicas == app.workload.replicas
    }

    def 'Package metadata maps logical roles to schema root classes'() {
        given:
        def metadata = new PackageMetadata('order-service', [
            application: OrderApplication.name,
            environment: EnvironmentProvider.name
        ])

        expect:
        metadata.modelType('application') == OrderApplication
        metadata.modelType('environment') == EnvironmentProvider
    }

    private static OrderApplication minimalApplication() {
        OrderApplication.Create.With {
            version '1.4.2'
            workload {
                replicas 2
            }
            config {
                reservationTimeout Duration.ofSeconds(30)
                maximumOrderSize 100
            }
            messaging {
                orderTopic {}
            }
        }
    }

}
