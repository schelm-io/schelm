// SPDX-License-Identifier: Apache-2.0
package io.schelm

import io.schelm.api.EnvironmentProvider
import io.schelm.api.ModelFileLoader
import io.schelm.api.ResourceClass
import io.schelm.api.ResourceClassDefinition
import io.schelm.environment.OrderEnvironment
import io.schelm.environment.OrderEnvironments
import io.schelm.ops.OpsEnvironment
import io.schelm.order.OrderApplication
import io.schelm.order.OrderAppOp
import io.schelm.order.OrderPreparer
import io.schelm.order.OrderPackage
import com.blackbuild.klum.ast.runtime.validation.KlumValidationException
import spock.lang.Specification

class OrderModelSpec extends Specification {
    private OrderAppOp testApplication
    private OrderAppOp prodApplication
    private EnvironmentProvider environmentProvider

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
        testApplication.environment instanceof OrderEnvironment
        prodApplication.environment instanceof OrderEnvironment
        !testApplication.environment.is(environmentProvider.environments.test)
        !prodApplication.environment.is(environmentProvider.environments.prod)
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
        environmentProvider.environments.keySet() == ['test', 'prod'] as Set
        testDefinition.cpu == '250m'
        testDefinition.memory == '512Mi'
        prodDefinition.cpu == '1'
        prodDefinition.memory == '2Gi'
    }

    def 'environment instances inherit shared operator defaults'() {
        given:
        loadModel()

        expect:
        environmentProvider.environments.keySet() == ['test', 'prod'] as Set
        environmentProvider.environments.values().every { environment ->
            environment.messaging.topicNaming.template == '{application}-{topic}' &&
                environment.messaging.userNaming == '{application}-{environment}-kafka' &&
                environment.database.port == 5432 &&
                environment.vault.address == 'https://vault.example.com'
        }
    }

    def 'Order Environment composes Operations facts with application-specific facts'() {
        given:
        loadModel()
        OpsEnvironment source = environmentProvider.environments.test as OpsEnvironment

        expect:
        testApplication.environment.name == source.name
        testApplication.environment.messaging.bootstrapServers == source.messaging.bootstrapServers
        testApplication.messaging.facts.is(testApplication.environment.messaging)
        !testApplication.messaging.facts.is(source.messaging)
        testApplication.environment.database.host == source.database.host
        testApplication.database.is(testApplication.environment.database)
        !testApplication.database.is(source.database)
        testApplication.environment.network.baseDomain == source.network.baseDomain
        testApplication.environment.vault.root == source.vault.root
        testApplication.environment.auditDatabase.host == 'postgres-audit-test.database.svc'
        testApplication.environment.auditDatabase.port == 5432
    }

    def 'composition leaves the selected Operations Environment unchanged'() {
        given:
        loadModel()
        OpsEnvironment source = environmentProvider.environments.test as OpsEnvironment

        expect:
        source.class == io.schelm.supplier.SupplierEnvironment
        !source.properties.containsKey('auditDatabase')
        source.database.host == 'postgres-test.database.svc'
    }

    def 'missing Order-specific Environment facts fail with their model path'() {
        given:
        environmentProvider = sharedEnvironments()

        when:
        OrderEnvironment.Create.With(copyFrom: environmentProvider.environments.test, 'test') {}

        then:
        KlumValidationException exception = thrown()
        exception.message.contains('auditDatabase')
    }

    private void loadModel() {
        environmentProvider = sharedEnvironments()
        OrderEnvironments inputs = OrderEnvironments.Create.ForBase(environmentProvider,
            source('order-model', 'environments.acme-order-environments.yaml'))
        def application = ModelFileLoader.load(OrderApplication,
            source('order-model', 'application.acme-order-application.yaml'))
        def preparer = new OrderPreparer()
        testApplication = preparer.prepare(OrderPackage.METADATA, application, inputs.environments.test)
        prodApplication = preparer.prepare(OrderPackage.METADATA, application, inputs.environments.prod)
    }

    private static File source(String module, String name) {
        new File(System.getProperty('schelm.operatorDirectory'), "$module/models/$name")
    }

    private static EnvironmentProvider sharedEnvironments() {
        ModelFileLoader.load(EnvironmentProvider,
            source('environment-model', 'environments.acme-platform-environments.groovy'))
    }
}
