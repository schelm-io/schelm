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
        app.database.facts.is(app.environment.database)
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
        OrderApplication.Create.ForEnvironment(minimalEnvironment()) {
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
        OrderApplication app = OrderApplication.Create.ForEnvironment(minimalEnvironment()) {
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
        OrderApplication.Create.ForEnvironment(minimalEnvironment()) {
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
        OrderApplication app = OrderApplication.Create.ForEnvironment(minimalEnvironment()) {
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
        OrderApplication.Create.ForEnvironment(minimalEnvironment()) {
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
        OrderApplication.Create.ForEnvironment(minimalEnvironment()) {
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

    def 'ForEnvironment links the exact selected OrderEnvironment'() {
        given:
        OrderEnvironment selectedEnvironment = OrderEnvironment.Create.With('test') {
            messaging { bootstrapServers 'kafka-test:9093' }
            database { host 'postgres-test.database.svc'; port 5432 }
            auditDatabase { host 'postgres-audit-test.database.svc' }
        }

        when:
        OrderApplication app = minimalApplication(selectedEnvironment)

        then:
        app.environment.is(selectedEnvironment)
        app.messaging.facts.is(selectedEnvironment.messaging)
        app.database.facts.is(selectedEnvironment.database)
        !app.properties.containsKey('environmentProvider')
    }

    def 'ForEnvironment materializes a deferred application recipe in one lifecycle'() {
        given:
        OrderEnvironment selectedEnvironment = minimalEnvironment()
        OrderApplication applicationRecipe = OrderApplication.Create.Template.With {
            version '1.4.2'
            workload { replicas 2 }
            config {
                reservationTimeout Duration.ofSeconds(30)
                maximumOrderSize 100
            }
            messaging { orderTopic {} }
        }

        when:
        OrderApplication app = OrderApplication.Template.With(applicationRecipe) {
            OrderApplication.Create.ForEnvironment(selectedEnvironment)
        }

        then:
        app.environment.is(selectedEnvironment)
        app.messaging.facts.is(selectedEnvironment.messaging)
        app.database.facts.is(selectedEnvironment.database)
        app.version == '1.4.2'
        app.config.reservationTimeout == Duration.ofSeconds(30)
        app.messaging.orderTopic.partitions == 8
    }

    def 'copyFrom selects the completed donor Environment by identity without mutating the receiver'() {
        given:
        OrderApplication donor = minimalApplication()
        OrderEnvironment receiver = OrderEnvironment.Create.With(copyFrom: donor.environment, 'receiver') {
            messaging { bootstrapServers 'receiver-kafka:9093' }
        }

        when:
        OrderApplication copy = OrderApplication.Create.ForEnvironment(receiver) {
            workload { replicas 7 }
            copyFrom donor
        }

        then:
        copy.environment.is(donor.environment)
        copy.messaging.facts.is(donor.environment.messaging)
        copy.database.facts.is(donor.environment.database)
        !copy.messaging.is(donor.messaging)
        !copy.workload.is(donor.workload)
        copy.workload.replicas == donor.workload.replicas
        receiver.name == 'receiver'
        receiver.messaging.bootstrapServers == 'receiver-kafka:9093'
        donor.environment.messaging.bootstrapServers == 'kafka-test:9093'
    }

    def 'copyFrom with a null donor Environment preserves the selected completed receiver'() {
        given:
        OrderEnvironment receiver = minimalEnvironment()

        when:
        OrderApplication copy = OrderApplication.Create.ForEnvironment(receiver) {
            copyFrom([
                environment: null,
                version: '1.4.2',
                workload: [replicas: 2],
                config: [reservationTimeout: Duration.ofSeconds(30), maximumOrderSize: 100]
            ])
        }

        then:
        copy.environment.is(receiver)
        copy.messaging.facts.is(receiver.messaging)
        copy.database.facts.is(receiver.database)
    }

    def 'OrderApplication cannot complete before an Environment is selected'() {
        when:
        OrderApplication.Create.With {
            version '1.4.2'
            workload { replicas 2 }
            config {
                reservationTimeout Duration.ofSeconds(30)
                maximumOrderSize 100
            }
            messaging { orderTopic {} }
        }

        then:
        KlumValidationException exception = thrown()
        exception.message.contains('environment')
    }

    def 'ForEnvironment reports missing messaging facts at the bound Domain'() {
        given:
        OrderEnvironment selectedEnvironment = OrderEnvironment.Create.With('test') {
            database { host 'postgres-test.database.svc'; port 5432 }
            auditDatabase { host 'postgres-audit-test.database.svc' }
        }

        when:
        minimalApplication(selectedEnvironment)

        then:
        Exception exception = thrown()
        FactResolutionException factFailure = exception.cause.cause as FactResolutionException
        factFailure.message.contains('OrderApplication.messaging')
        factFailure.factName == 'messaging'
        factFailure.domainField == 'facts'
        factFailure.message.contains('Available Facts: auditDatabase')
    }

    def 'ForEnvironment selects database facts by their Environment field name'() {
        given:
        OrderEnvironment selectedEnvironment = minimalEnvironment()

        when:
        OrderApplication app = minimalApplication(selectedEnvironment)

        then:
        app.database.facts.is(selectedEnvironment.database)
        !app.database.facts.is(selectedEnvironment.auditDatabase)
    }

    def 'ForEnvironment reports missing database facts at the bound Domain'() {
        given:
        OrderEnvironment selectedEnvironment = OrderEnvironment.Create.With('test') {
            messaging { bootstrapServers 'kafka-test:9093' }
            auditDatabase { host 'postgres-audit-test.database.svc'; port 5432 }
        }

        when:
        minimalApplication(selectedEnvironment)

        then:
        Exception exception = thrown()
        FactResolutionException factFailure = exception.cause.cause as FactResolutionException
        factFailure.message.contains('OrderApplication.database')
        factFailure.factName == 'database'
        factFailure.domainField == 'facts'
        factFailure.message.contains('Available Facts: auditDatabase, messaging')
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

    private static OrderApplication minimalApplication(
        OrderEnvironment selectedEnvironment = minimalEnvironment()
    ) {
        OrderApplication.Create.ForEnvironment(selectedEnvironment) {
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

    private static OrderEnvironment minimalEnvironment() {
        OrderEnvironment.Create.With('test') {
            messaging { bootstrapServers 'kafka-test:9093' }
            database { host 'postgres-test.database.svc'; port 5432 }
            auditDatabase { host 'postgres-audit-test.database.svc' }
        }
    }
}
