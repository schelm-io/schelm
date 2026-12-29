// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import io.schelm.binding.Provides
import io.schelm.renderexec.RunKey
import spock.lang.Specification

class OperationsPublicationsSpec extends Specification {
    def 'aliases and advertised interfaces select the same original; a type default is an exact key'() {
        given:
        def original = AliasPostgres.Create.With(host: 'database.test', keys: ['orders.database', 'billing/database'])
        def inventory = FactInventory.collect('inventory/main.database.yaml', [FactEntry.model('main', original, [])])
        def bindings = bindings(inventory)

        expect:
        inventory.facts.keySet() == ['main'] as Set
        bindings.require('orders', 'database', null, PostgresFacts, 'orders.database').is(original)
        bindings.require('billing', 'database', null, PostgresFacts, 'billing/database').is(original)
        bindings.require('endpoint', 'database', null, EndpointView, 'orders.database').is(original)
        bindings.requireUnique('unique', 'database', null, PostgresFacts).is(original)

        when:
        bindings.require('defaultKey', 'database', null, PostgresFacts, RunKey.forType(PostgresFacts).name())

        then:
        def missing = thrown(FactSelectionFailure)
        missing.reason == FactSelectionFailure.Reason.MISSING

        when:
        bindings.require('baseType', 'database', null, DatabaseFacts, 'orders.database')

        then:
        def wrongType = thrown(FactSelectionFailure)
        wrongType.reason == FactSelectionFailure.Reason.WRONG_TYPE
    }

    def 'an annotated direct Fact keeps its handle and advertises its authored aliases'() {
        given:
        def selected = ModelFileLoader.fromMap(PublicationEnvironment,
            [inlineDatabase: [host: 'inline.test', keys: ['inline.database']]], 'stages/test.yaml', 'test')
        def bindings = FactBindings.forPackage(selected, 'orders', null)

        expect:
        selected.facts['inlineDatabase'].is(selected.inlineDatabase)
        bindings.require('database', 'database', null, PostgresFacts, 'inline.database').is(selected.inlineDatabase)

        when:
        bindings.require('handle', 'database', null, PostgresFacts, 'inlineDatabase')

        then:
        def failure = thrown(FactSelectionFailure)
        failure.reason == FactSelectionFailure.Reason.MISSING
    }

    def 'unique selection distinguishes equal-valued original Facts offered under different keys'() {
        given:
        def first = PostgresFacts.Create.With(host: 'database.test')
        def second = PostgresFacts.Create.With(host: 'database.test')
        assert first == second && !first.is(second)
        def inventory = FactInventory.collect('stages/test.yaml', [
            FactEntry.named('first', first, ['first'], PostgresFacts),
            FactEntry.named('second', second, ['second'], PostgresFacts),
        ])

        when:
        bindings(inventory).requireUnique('database', 'database', null, PostgresFacts)

        then:
        def failure = thrown(FactSelectionFailure)
        failure.reason == FactSelectionFailure.Reason.AMBIGUOUS
        failure.candidates == ['first', 'second']
    }

    def 'a replacement drops every old publication and a role assignment redirects only its role'() {
        given:
        def shared = group(['orders.database', 'billing.database'], 'database.test', 'legacy.database')
        def prod = AliasPostgres.Create.With(host: 'database.prod', keys: ['orders.database', 'billing.database', 'prod.database'])
        def dedicated = AliasPostgres.Create.With(host: 'dedicated.prod', keys: ['dedicated.database'])
        def collector = new FactInventory.Collector()
        collector.shared('inventory/shared.yaml', shared.factEntries(), shared)
        def test = collector.finish()
        collector.stage('stages/prod.database.yaml', [FactEntry.model('main', prod, [])], ['main'])
        collector.stage('stages/dedicated.database.yaml', [FactEntry.model('dedicated', dedicated, [])], [])
        def effective = collector.finish()
        def roles = FactAssignments.Create.With('orders') { roles database: 'dedicated' }
        def prodBindings = bindings(effective, roles)

        expect:
        prodBindings.require('database', 'database', null, PostgresFacts, 'orders.database').is(dedicated)
        prodBindings.require('billing', 'database', null, PostgresFacts, 'billing.database').is(prod)
        prodBindings.require('newAlias', 'database', null, EndpointView, 'prod.database').is(prod)
        prodBindings.verifyAllAssignmentsClaimed()
        effective.facts['main'].is(prod)
        effective.origin('main') == 'stages/prod.database.yaml#/'
        effective.replacedOrigin('main') == 'inventory/shared.yaml#/server'
        bindings(test).require('billing', 'database', null, PostgresFacts, 'billing.database').is(shared.server)
        bindings(test).require('legacy', 'database', null, PostgresFacts, 'legacy.database').is(shared.server)

        when:
        prodBindings.require('legacy', 'database', null, PostgresFacts, 'legacy.database')

        then:
        def missing = thrown(FactSelectionFailure)
        missing.reason == FactSelectionFailure.Reason.MISSING

        when:
        bindings(effective, roles).require('database', 'database', null, DatabaseFacts, 'billing.database')

        then:
        def incompatible = thrown(FactSelectionFailure)
        incompatible.reason == FactSelectionFailure.Reason.WRONG_TYPE
        incompatible.factName == 'dedicated'
    }

    def 'the shared tier rejects address conflicts even if a stage would replace one handle'() {
        given:
        def first = AliasPostgres.Create.With(host: 'first.test', keys: ['orders.database'])
        def duplicate = AliasPostgres.Create.With(host: 'second.test', keys: ['orders.database'])
        def collector = new FactInventory.Collector()
        collector.shared('inventory/main.database.yaml', [FactEntry.model('main', first, [])])

        when:
        collector.shared('inventory/duplicate.database.yaml', [FactEntry.model('other', duplicate, [])])

        then:
        def failure = thrown(FactPublicationFailure)
        failure.problem.contains('orders.database')
        failure.origin == 'inventory/main.database.yaml#/'
        failure.conflictingOrigin == 'inventory/duplicate.database.yaml#/'
    }

    def 'two publications on the same original still conflict at the same exact address'() {
        given:
        def group = group(['orders.database'], 'database.test', 'orders.database')

        when:
        new FactInventory.Collector().shared('inventory/group.yaml', group.factEntries(), group)

        then:
        def failure = thrown(FactPublicationFailure)
        failure.problem.contains('orders.database')
        failure.origin == 'inventory/group.yaml#/server'
        failure.conflictingOrigin.contains('#getPublishedServer')
    }

    private static FactBindings bindings(FactInventory inventory, FactAssignments assignments = null) {
        def selected = ModelFileLoader.fromMap(PublicationEnvironment, [:], 'stages/stage.yaml', 'stage',
            [externalFacts: inventory])
        FactBindings.forPackage(selected, 'orders', assignments)
    }

    private static AliasGroup group(List<String> aliases, String host, String groupKey) {
        AliasGroup.Create.FromStruct([server: [host: host, keys: aliases], groupKey: groupKey], 'inventory/shared.yaml')
    }
}

interface EndpointView {
    String getHost()
}

@DSL
@Provides(type = PostgresFacts, from = 'keys')
@Provides(type = EndpointView, from = 'keys')
class AliasPostgres extends PostgresFacts implements EndpointView {
    List<String> keys
}

@DSL
class AliasGroup implements FactProvider {
    AliasPostgres server
    String groupKey

    @Override Iterable<FactEntry> factEntries() { [FactEntry.model('main', server, ['server'])] }

    @Provides(type = PostgresFacts, from = 'groupKey')
    PostgresFacts getPublishedServer() { server }
}

@DSL class PublicationEnvironment extends Environment {
    AliasPostgres inlineDatabase
}
