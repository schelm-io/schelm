// SPDX-License-Identifier: Apache-2.0
package io.schelm.order.factassignment

import com.blackbuild.klum.ast.runtime.KlumBuilder
import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import io.schelm.api.ModelFileLoader
import spock.lang.Specification

class DatabaseAssignmentSpec extends Specification {
    final DatabaseEnvironments stages = ModelFileLoader.load(DatabaseEnvironments, model('environments.yaml'))
    final DatabaseEnvironment testStage = stages.environments['test']
    final DatabaseEnvironment prodStage = stages.environments['prod']

    def 'two applications use different Facts from the same completed Environment'() {
        given:
        def originalPath = KlumObjectSupport.of(testStage.pgB).modelPath

        when:
        def order = ModelFileLoader.load(OrderDatabaseApplication, model('order.yaml'), [environment: testStage])
        def billing = ModelFileLoader.load(BillingDatabaseApplication, model('billing-test.yaml'), [environment: testStage])

        then:
        order.environment.is(testStage)
        billing.environment.is(testStage)
        order.database.facts.is(testStage.pgB)
        KlumObjectSupport.of(order.database.facts).modelPath == originalPath
        order.audit.facts.is(testStage.pgC)
        billing.database.facts.is(testStage.pgA)
        connections(order) == [database: 'pg-b.test.internal:5432', audit: 'pg-c.test.internal:5432']
        connections(billing) == [database: 'pg-a.test.internal:5432']
    }

    def 'an explicit Prod specialization changes one selection before linking'() {
        given:
        File specialization = model('order-prod.yaml')

        when:
        def order = ModelFileLoader.load(OrderDatabaseApplication, model('order.yaml'), [environment: prodStage], {
            (delegate as KlumBuilder).applyStruct(ModelFileLoader.readYaml(specialization), specialization.absolutePath)
        })

        then:
        order.environment.is(prodStage)
        order.database.facts.is(prodStage.pgA)
        order.audit.facts.is(prodStage.pgC)
        connections(order) == [database: 'pg-a.prod.internal:5432', audit: 'pg-c.prod.internal:5432']
    }

    def 'a required role reports a missing, blank, unknown or wrong-type selection'() {
        when:
        ModelFileLoader.loadYaml(BillingDatabaseApplication, "version: '1.0.0'\n${input}", 'billing.yaml', null,
            [environment: testStage])

        then:
        def failure = thrown(RuntimeException)
        messages(failure).any { it.contains("test/BillingDatabaseApplication.database: ${diagnostic}") }

        where:
        input                                   | diagnostic
        ''                                      | 'PostgreSQL Fact name required'
        'database: {factName: " "}'              | 'PostgreSQL Fact name required'
        'database: {factName: pgUnknown}'        | "unknown or unconfigured Fact 'pgUnknown'; available PostgreSQL Facts: [pgA, pgB, pgC]"
        'database: {factName: messaging}'        | "Fact 'messaging' has type KafkaFacts; expected PostgresFacts"
    }

    def 'using the Order base alone in Prod reports the unavailable Test selection'() {
        when:
        ModelFileLoader.load(OrderDatabaseApplication, model('order.yaml'), [environment: prodStage])

        then:
        def failure = thrown(RuntimeException)
        messages(failure).any {
            it.contains("prod/OrderDatabaseApplication.database: unknown or unconfigured Fact 'pgB'")
        }
    }

    def 'an explicit Groovy link remains authoritative when it belongs to the stage'() {
        given:
        def explicit = testStage.pgB

        when:
        def billing = BillingDatabaseApplication.Create.With(environment: testStage, version: '1.0.0') {
            database {
                if (requestedFact != null) factName requestedFact
                facts explicit
            }
        }

        then:
        billing.database.facts.is(testStage.pgB)

        where:
        requestedFact << [null, 'pgB']
    }

    def 'an explicit link to a different stage or Fact fails validation'() {
        given:
        def explicit = otherStage ? prodStage.pgA : testStage.pgB

        when:
        BillingDatabaseApplication.Create.With(environment: testStage, version: '1.0.0') {
            database {
                if (!otherStage) factName 'pgA'
                facts explicit
            }
        }

        then:
        def failure = thrown(RuntimeException)
        messages(failure).any { it.contains(diagnostic) }

        where:
        otherStage | diagnostic
        false      | "explicit PostgreSQL link conflicts with requested Fact 'pgA'"
        true       | 'explicit PostgreSQL link is outside the selected Environment'
    }

    private static File model(String name) {
        new File(DatabaseAssignmentSpec.getResource("/fact-assignment/${name}").toURI())
    }

    // Stand-in for a renderer: it reads the completed links and applies no selection rules.
    private static Map<String, String> connections(DatabaseApplication application) {
        application.getAllDomains(AssignedPostgres).collectEntries { role, database ->
            [(role): "${database.facts.host}:${database.facts.port}".toString()]
        }
    }

    private static List<String> messages(Throwable failure) {
        def result = []
        for (def cause = failure; cause != null; cause = cause.cause) {
            result.add(cause.message ?: '')
        }
        result
    }
}
