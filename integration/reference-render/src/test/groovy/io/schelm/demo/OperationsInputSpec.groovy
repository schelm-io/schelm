// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import io.schelm.renderexec.RenderExecutionException
import io.schelm.renderscript.PackageScriptFailure
import io.schelm.api.*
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

    def 'both deployments borrow original Facts from the same Operations Environment'() {
        given:
        def selected = ReferenceInputs.environment('prod')
        def order = ReferenceInputs.prepare('order', selected, ReferenceInputs.application('order')).view()
        def worker = ReferenceInputs.prepare('worker', selected, ReferenceInputs.application('worker')).view()

        expect:
        order.environment.is(selected)
        worker.environment.is(selected)
        order.messaging.facts.is(selected.messaging)
        worker.services.messaging.facts.is(selected.messaging)
        order.database.is(selected.database)
        order.environment.auditDatabase.host == 'postgres-audit-prod.database.svc'
        selected.messaging.credentialManagement == KafkaCredentialManagement.OPERATOR_PROVIDED
    }

    def 'missing audit is an Order preparation failure even when no Script reads it'() {
        given:
        def selected = io.schelm.ops.OpsEnvironment.Create.With('test') {
            database { host 'database.test'; port 5432 }
        }

        when:
        ReferenceInputs.prepare('order', selected, ReferenceInputs.application('order'))

        then:
        def failure = thrown(FactSelectionFailure)
        failure.reason == FactSelectionFailure.Reason.MISSING
        failure.role == 'auditDatabase'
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
        def selected = io.schelm.ops.OpsEnvironment.Create.With(copyFrom: ReferenceInputs.environment('test'), 'test') {
            kafkaDeployments {
                kafkaDeployment('order-worker') { topicResourceNames typo: 'wrong-topic' }
            }
        }
        def application = ReferenceInputs.application('worker')

        when:
        ReferenceInputs.rendered('worker', selected, application)

        then:
        IllegalArgumentException failure = thrown()
        String diagnostic = failure.message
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
