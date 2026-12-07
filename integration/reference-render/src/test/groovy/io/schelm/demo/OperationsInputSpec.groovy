// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import io.schelm.renderexec.RenderExecutionException
import io.schelm.renderscript.PackageScriptFailure
import io.schelm.api.*
import io.schelm.environment.OrderEnvironment
import io.schelm.environment.OrderEnvironments
import io.schelm.order.OrderApplicationAssembler
import io.schelm.worker.WorkerApplicationAssembler
import io.schelm.worker.WorkerEnvironments
import com.blackbuild.klum.ast.runtime.validation.KlumValidationException
import groovy.yaml.YamlSlurper
import spock.lang.Specification

/** Exercises actual published Operations inputs and the same entry point used by GitOps rendering. */
class OperationsInputSpec extends Specification {
    def '#application in #stage renders identities from the versioned Environment input'() {
        when:
        List<Map> documents = render(application, stage)
        Map user = documents.find { it.kind == 'KafkaUser' }

        then:
        user.metadata.name == userName
        user.spec.authorization.acls.find { it.resource.type == 'group' }.resource.name == groupName
        if (secretName == null) {
            assert !user.spec.authentication.containsKey('password')
        } else {
            assert user.spec.authentication.password == [valueFrom: [secretKeyRef: [name: secretName, key: 'password']]]
        }

        where:
        application | stage  | userName                  | groupName                    | secretName
        'order'     | 'test' | 'order-test-client'       | 'order-test-consumers'       | null
        'order'     | 'prod' | 'order-prod-client'       | 'order-prod-consumers'       | 'order-prod-kafka-credentials'
        'worker'    | 'test' | 'order-worker-test-kafka' | 'order-worker-test-kafka-cg' | null
        'worker'    | 'prod' | 'worker-prod-client'      | 'worker-prod-consumers'      | 'worker-prod-kafka-credentials'
    }

    def 'resource-name input changes Kubernetes identity while physical names stay consistent'() {
        expect:
        render('order', 'test').find { it.kind == 'KafkaTopic' && it.metadata.name == 'order-test-cancellations' }
            .spec.topicName == 'order-service-cancellationTopic'
        render('order', 'test').find { it.kind == 'KafkaUser' }.metadata.labels['app.kubernetes.io/part-of'] == 'order-test'
        render('order', 'prod').find { it.kind == 'KafkaUser' }.metadata.annotations['schelm.example.com/input'] == 'operations-model'
        render('worker', 'prod').find { it.kind == 'KafkaTopic' && it.metadata.name == 'worker-prod-jobs' }
            .spec.topicName == 'order-worker-jobs'
    }

    def 'completed Operations Environments are bound by identity and do not change shared inputs'() {
        given:
        EnvironmentProvider shared = ReferenceInputs.sharedEnvironments()
        OrderEnvironments order = ReferenceInputs.orderEnvironments(shared)
        WorkerEnvironments worker = ReferenceInputs.workerEnvironments(shared)
        def orderApplication = ReferenceInputs.application('order', order.environments.prod)
        def workerApplication = ReferenceInputs.application('worker', worker.environments.prod)

        expect:
        orderApplication.environment.is(order.environments.prod)
        order.sourceEnvironments.is(shared)
        worker.sourceEnvironments.is(shared)
        orderApplication.messaging.facts.is(order.environments.prod.messaging)
        workerApplication.environment.is(worker.environments.prod)
        workerApplication.services.messaging.facts.is(worker.environments.prod.messaging)
        orderApplication.environment.auditDatabase.host == 'postgres-audit-prod.database.svc'
        shared.environments.prod.messaging.credentialManagement == KafkaCredentialManagement.PLATFORM_GENERATED
        shared.environments.values().every { it.kafkaDeployments.isEmpty() }
        !shared.environments.prod.properties.containsKey('auditDatabase')
        !order.environments.prod.messaging.is(shared.environments.prod.messaging)
    }

    def 'copying the base Environment requires the target key and validates required subtype input'() {
        given:
        def shared = ReferenceInputs.sharedEnvironments().environments.test

        when:
        OrderEnvironment.Create.With(copyFrom: shared, 'order-specific') {}

        then:
        KlumValidationException failure = thrown()
        failure.message.contains('auditDatabase')
        shared.name == 'test'

        when:
        OrderEnvironment target = OrderEnvironment.Create.With(copyFrom: shared, 'order-specific') {
            auditDatabase { host 'audit.database.svc'; port 5432 }
        }

        then:
        target.name == 'order-specific'
        target.database.host == shared.database.host
        !target.database.is(shared.database)
        shared.name == 'test'
    }

    def 'partial credential references fail before rendering'() {
        when:
        KafkaDeploymentInput.Create.With('order-service') {
            credentialSecret { name 'credentials' }
        }

        then:
        KlumValidationException failure = thrown()
        failure.message.contains('credentialSecret')
        failure.message.contains('key')
    }

    def 'unknown topic-resource overrides report the Package and Environment'() {
        given:
        WorkerEnvironments inputs = ReferenceInputs.workerEnvironments(ReferenceInputs.sharedEnvironments())
        def selected = io.schelm.supplier.SupplierEnvironment.Create.With(copyFrom: inputs.environments.test, 'test') {
            kafkaDeployments {
                kafkaDeployment('order-worker') { topicResourceNames typo: 'wrong-topic' }
            }
        }
        def application = ReferenceInputs.application('worker', selected)

        when:
        ReferenceInputs.rendered('worker', application)

        then:
        PackageScriptFailure failure = thrown()
        def execution = failure.cause
        execution instanceof RenderExecutionException
        execution.phase() == RenderExecutionException.Phase.SHARED
        execution.source().relativePath() == 'provide-kafka-topics.render.groovy'
        String diagnostic = execution.cause.cause.message
        diagnostic.contains("Package 'order-worker'")
        diagnostic.contains("Environment 'test'")
        diagnostic.contains('unknown topicResourceNames: [typo]')
        diagnostic.contains('Available topics: [jobs]')
    }

    def 'unknown stages are rejected at Operations input selection'() {
        when:
        RenderApplications.main(['order', 'missing'] as String[])

        then:
        IllegalArgumentException failure = thrown()
        failure.message.contains("Unknown Environment 'missing'")
        failure.message.contains('prod, test')
    }

    private static List<Map> render(String application, String stage) {
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        PrintStream previous = System.out
        try {
            System.setOut(new PrintStream(output))
            RenderApplications.main([application, stage] as String[])
        } finally {
            System.setOut(previous)
        }
        output.toString('UTF-8').split('(?m)^---$').findAll { !it.isBlank() }.collect {
            new YamlSlurper().parseText(it) as Map
        }
    }
}
