// SPDX-License-Identifier: Apache-2.0
package io.schelm

import io.schelm.api.FactBindings
import io.schelm.api.FactSelectionFailure
import io.schelm.api.ModelFileLoader
import io.schelm.api.ResourceClass
import io.schelm.api.ResourceClassDefinition
import io.schelm.ops.OpsEnvironment
import io.schelm.order.OrderApplication
import io.schelm.order.OrderAppOp
import io.schelm.order.OrderPreparer
import io.schelm.order.OrderPackage
import spock.lang.Specification

class OrderModelSpec extends Specification {
    private OrderAppOp testApplication
    private OrderAppOp prodApplication

    def 'demo model loads without errors'() {
        when:
        loadModel()

        then:
        noExceptionThrown()
    }

    def 'application recipe defines the reference application values'() {
        given:
        loadModel()

        expect:
        testApplication.version == '1.4.2'
        testApplication.application.workload.resourceClass == ResourceClass.MEDIUM
        testApplication.application.messaging.orderTopic.partitions == 8
        prodApplication.version == '1.4.2'
    }

    def 'the same completed Application is paired with test and prod'() {
        given:
        loadModel()

        expect:
        testApplication.environment instanceof OpsEnvironment
        prodApplication.environment instanceof OpsEnvironment
        testApplication.environment.name == 'test'
        prodApplication.environment.name == 'prod'
        testApplication.application.is(prodApplication.application)
        testApplication.messaging.facts.is(testApplication.environment.messaging)
        prodApplication.messaging.facts.is(prodApplication.environment.messaging)
        !testApplication.messaging.facts.is(prodApplication.messaging.facts)
        testApplication.database.is(testApplication.environment.database)
        prodApplication.database.is(prodApplication.environment.database)
        !testApplication.database.is(testApplication.environment.auditDatabase)
        testApplication.version == prodApplication.version
        testApplication.application.workload.resourceClass == prodApplication.application.workload.resourceClass
    }

    def 'environment script resolves the reference resource policies'() {
        given:
        loadModel()
        ResourceClassDefinition testDefinition = testApplication.environment
            .resolveResourceClass(testApplication.application.workload.resourceClass)
        ResourceClassDefinition prodDefinition = prodApplication.environment
            .resolveResourceClass(prodApplication.application.workload.resourceClass)

        expect:
        testDefinition.cpu == '250m'
        testDefinition.memory == '512Mi'
        prodDefinition.cpu == '1'
        prodDefinition.memory == '2Gi'
    }

    def 'environment instances inherit shared operator defaults'() {
        given:
        loadModel()

        expect:
        [testApplication.environment, prodApplication.environment].every { environment ->
            environment.messaging.topicNaming.template == '{application}-{topic}' &&
                environment.messaging.userNaming == '{application}-{environment}-kafka' &&
                environment.database.port == 5432 &&
                environment.vault.address == 'https://vault.example.com'
        }
    }

    def 'Order checks the Operations audit Fact even when its configuration does not consume it'() {
        given:
        def app = ModelFileLoader.load(OrderApplication, source('order-model', 'application.acme-order-application.yaml'))
        def selected = OpsEnvironment.Create.With('test') { database { host 'database.test'; port 5432 } }

        when:
        prepare(app, selected)

        then:
        def failure = thrown(FactSelectionFailure)
        failure.reason == FactSelectionFailure.Reason.MISSING
        failure.role == 'auditDatabase'
    }

    private void loadModel() {
        def application = ModelFileLoader.load(OrderApplication,
            source('order-model', 'application.acme-order-application.yaml'))
        testApplication = prepare(application, environment('test'))
        prodApplication = prepare(application, environment('prod'))
    }

    private static OrderAppOp prepare(OrderApplication app, OpsEnvironment selected) {
        new OrderPreparer().prepare(OrderPackage.METADATA, app, selected,
            FactBindings.forPackage(selected, OrderPackage.METADATA.id, null))
    }

    private static File source(String module, String name) {
        new File(System.getProperty('schelm.operatorDirectory'), "$module/models/$name")
    }

    private static OpsEnvironment environment(String stage) {
        ModelFileLoader.loadKeyed(OpsEnvironment, source('environment-model', stage + '.yaml'), stage, OpsEnvironment.classLoader)
    }
}
