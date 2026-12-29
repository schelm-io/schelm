// SPDX-License-Identifier: Apache-2.0
package io.schelm.order.factassignment

import io.schelm.api.*
import spock.lang.*

class DatabaseAssignmentSpec extends Specification {
    @Tag("documentary")
    @See("https://github.com/schelm-io/schelm/blob/main/examples/order/FACT-ASSIGNMENT.md#reusing-one-completed-application")
    @Issue("https://github.com/schelm-io/schelm/issues/112")
    def 'the same completed Application borrows Facts from Test then Prod then Test'() {
        given:
        def order = ModelFileLoader.load(OrderDatabaseApplication, model('order.yaml'))
        def billing = ModelFileLoader.load(BillingDatabaseApplication, model('billing.yaml'))
        def environments = [test: environment('test'), prod: environment('prod')]

        when:
        def test = bind(order, environments.test)
        def prod = bind(order, environments.prod)
        def replay = bind(order, environments.test)
        def billingBindings = FactBindings.forPackage(environments.test, 'billing', assignments('billing', 'test'))
        def billingDatabase = billingBindings.require('database', 'database', billing.database, PostgresFacts)
        billingBindings.verifyAllAssignmentsClaimed()

        then:
        [test, prod, replay]*.primary*.host == ['pg-b.test.internal', 'pg-a.prod.internal', 'pg-b.test.internal']
        [test, prod, replay]*.archive*.host == ['pg-c.test.internal', 'pg-c.prod.internal', 'pg-c.test.internal']
        test.primary.is(environments.test.pgB)
        prod.primary.is(environments.prod.pgA)
        test.archive.is(replay.archive) && test.archive.is(environments.test.pgC)
        prod.archive.is(environments.prod.pgC)
        billingDatabase.is(environments.test.pgA)
        order.records.archive.runtime instanceof DmlAccess
        !order.hasProperty('environment')
    }

    def 'an assignment file rejects a malformed role before binding'() {
        when:
        ModelFileLoader.loadYaml(FactAssignments, "roles: {'records..audit': pgC}",
            'invalid-assignments.yaml', 'order')

        then:
        def failure = thrown(com.blackbuild.klum.ast.runtime.validation.KlumValidationException)
        failure.message.contains('qualified role segments')
    }

    def 'selection failures identify the roles and both completed source Models'() {
        given:
        def order = ModelFileLoader.load(OrderDatabaseApplication, model('order.yaml'))
        def environment = environment('test')
        def bindings = FactBindings.forPackage(environment, 'order', assignments('order', 'test'))

        when:
        if (scenario == 'ambiguous') {
            FactBindings.forPackage(environment, 'unassigned', null).requireUnique('database', 'database', order.database, PostgresFacts)
        } else if (scenario == 'wrong type') {
            bindings.require('other', 'database', order.database, PostgresFacts, 'messaging')
        } else if (scenario == 'conflict') {
            bindings.require('database', 'database', order.database, PostgresFacts, null, environment.pgC)
        } else {
            bindings.require('other', 'database', order.database, PostgresFacts, 'missing')
        }

        then:
        FactSelectionFailure error = thrown()
        error.reason == reason
        error.domainPath == 'database'
        error.source && error.factSource
        error.candidates == candidates
        error.actualType == actualType

        where:
        scenario     | reason                                | candidates           | actualType
        'ambiguous'  | FactSelectionFailure.Reason.AMBIGUOUS  | ['pgA', 'pgB', 'pgC'] | null
        'wrong type' | FactSelectionFailure.Reason.WRONG_TYPE | [KafkaFacts.name]    | KafkaFacts.name
        'conflict'   | FactSelectionFailure.Reason.CONFLICT   | ['pgA', 'pgB', 'pgC'] | PostgresFacts.name
        'missing'    | FactSelectionFailure.Reason.MISSING    | ['pgA', 'pgB', 'pgC'] | null
    }

    private static Map bind(OrderDatabaseApplication order, DatabaseEnvironment selected) {
        FactBindings bindings = FactBindings.forPackage(selected, 'order', assignments('order', selected.name))
        def primary = bindings.require('database', 'database', order.database, PostgresFacts)
        def archive = bindings.mount('records', 'records').require('audit', 'archive', order.records.archive, PostgresFacts)
        bindings.verifyAllAssignmentsClaimed()
        [primary: primary, archive: archive]
    }

    private static DatabaseEnvironment environment(String stage) {
        ModelFileLoader.loadKeyed(DatabaseEnvironment, model(stage + '.yaml'), stage, DatabaseEnvironment.classLoader)
    }

    private static FactAssignments assignments(String application, String stage) {
        ModelFileLoader.loadKeyed(FactAssignments, model(application + '-' + stage + '.yaml'), application, FactAssignments.classLoader)
    }

    private static File model(String name) {
        new File(DatabaseAssignmentSpec.getResource("/fact-assignment/$name").toURI())
    }
}
