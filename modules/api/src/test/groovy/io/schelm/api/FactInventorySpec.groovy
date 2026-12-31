// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.PostApply
import com.blackbuild.klum.ast.PostTree
import com.blackbuild.klum.ast.Validate
import com.blackbuild.klum.ast.runtime.KlumBuilder
import spock.lang.Specification
import spock.lang.Issue
import spock.lang.See
import spock.lang.Tag

class FactInventorySpec extends Specification {
    @Tag('documentary')
    @Issue('https://github.com/schelm-io/schelm/issues/116')
    @See('https://github.com/schelm-io/schelm/blob/main/docs/contracts/independent-operations.md#selecting-original-facts')
    def 'a completed keyed group and its assignment expose the original Fact'() {
        given:
        def environment = ModelFileLoader.loadYaml(InventoryEnvironment, '''
            primary:
              endpoints:
                pg-main: {host: database.test}
            ''', 'stages/test.yaml', 'test')
        def assignments = ModelFileLoader.loadYaml(FactAssignments,
            'roles: {database: pg-main}', 'assignments/orders-test.yaml', 'orders')
        def original = environment.primary.endpoints['pg-main']
        def bindings = FactBindings.forPackage(environment, 'orders', assignments, 'stages/test.yaml')

        expect:
        environment.facts['pg-main'].is(original)
        bindings.require('database', 'database', null, InventoryEndpoint).is(original)

        when:
        bindings.verifyAllAssignmentsClaimed()

        then:
        noExceptionThrown()
    }

    @Tag('documentary')
    @Issue('https://github.com/schelm-io/schelm/issues/116')
    @See('https://github.com/schelm-io/schelm/blob/main/docs/contracts/independent-operations.md#composing-a-stage')
    def 'shared and stage sources preserve replacements and compose the Environment once'() {
        given:
        def group = ModelFileLoader.loadYaml(InventoryEndpoints,
            'endpoints: {pg-main: {host: database.test}, pg-archive: {host: archive.test}}',
            'inventory/databases.yaml', null)
        def replacement = ModelFileLoader.loadYaml(InventoryEndpoint, 'host: database.prod',
            'inventory/main.database.yaml', 'pg-main')
        def collector = new FactInventory.Collector()
        collector.shared('inventory/databases.yaml', group.factEntries())
        collector.stage('inventory/main.database.yaml', [FactEntry.model('pg-main', replacement, [])], ['pg-main'])
        def inventory = collector.finish()

        when:
        def environment = ModelFileLoader.fromMap(InventoryEnvironment,
            [registryBasePath: 'registry.test', primary: [endpoints: [backup: [host: 'backup.internal']]]],
            'stages/common.yaml', 'prod', [externalFacts: inventory]) {
            (delegate as KlumBuilder).applyStruct(
                [registryBasePath: 'registry.prod', archivePolicy: [databaseKey: 'backup']], 'stages/prod.yaml')
        }
        def effective = environment.factInventory('stages/common.yaml')

        then:
        environment.externalFacts.is(inventory)
        environment.registryBasePath == 'registry.prod'
        environment.applied == 2
        environment.completions == 1
        environment.facts.backup.is(environment.primary.endpoints.backup)
        effective.facts['pg-main'].is(replacement)
        effective.facts['pg-main'].getClass().is(InventoryEndpoint)
        effective.facts['pg-archive'].is(group.endpoints['pg-archive'])
        effective.origin('pg-main') == 'inventory/main.database.yaml#/'
        effective.replacedOrigin('pg-main') == 'inventory/databases.yaml#/endpoints/pg-main'
        effective.origin('backup') == 'stages/common.yaml#/primary/endpoints/backup'

        when:
        effective.facts.remove('pg-main')

        then:
        thrown(UnsupportedOperationException)
    }

    def 'a replaced original still cannot be registered again from another fragment'() {
        given:
        def original = InventoryEndpoint.Create.With('first') { host 'database.test' }
        def replacement = InventoryEndpoint.Create.With('first') { host 'database.prod' }
        def collector = new FactInventory.Collector()
        collector.shared('inventory/test#source.yaml', [FactEntry.model('first', original, ['entry/~first'])])
        collector.stage('inventory/prod.yaml', [FactEntry.model('first', replacement, [])], ['first'])

        when:
        collector.stage('inventory/other.yaml', [FactEntry.model('second', original, ['entry/~second'])], [])

        then:
        def failure = thrown(FactRegistrationFailure)
        failure.repeatedInstance
        failure.firstOrigin == 'inventory/test%23source.yaml#/entry~1~0first'
        failure.secondOrigin == 'inventory/other.yaml#/entry~1~0second'
    }

    def 'structured origins retain the full source and member while diagnostics stay bounded'() {
        given:
        def prefix = ['a' * 180, 'b' * 180, 'c' * 180].join('/')
        String shared = "${prefix}/shared%#source.yaml"
        String stage = "${prefix}/prod.yaml"
        String declaration = "${prefix}/ops.schelm.yaml"
        String member = ('x' * 540) + '/~tail'
        def original = InventoryEndpoint.Create.With('primary') { host 'database.test' }
        def replacement = InventoryEndpoint.Create.With('primary') { host 'database.prod' }
        def collector = FactInventory.Collector.forInspection(false)
        collector.shared(shared, [FactEntry.named('primary', original, [member], InventoryEndpoint)])
        collector.stage(stage, [FactEntry.named('primary', replacement, [member], InventoryEndpoint)],
            ['primary'], null, declaration, ['stages', 'prod', 'fragments', '0', 'replaces'])
        def inventory = collector.finish()

        expect:
        inventory.origin('primary') == "${stage}#/${'x' * 540}~1~0tail"
        inventory.publications('primary').first().origin() == inventory.origin('primary')
        inventory.replacedOrigin('primary') == "${prefix}/shared%25%23source.yaml#/${'x' * 540}~1~0tail"
        inventory.replacementDeclaration('primary') == "${declaration}#/stages/prod/fragments/0/replaces/0"

        when:
        collector.stage('other.yaml', [FactEntry.model('also-primary', replacement, [])], [])

        then:
        def failure = thrown(FactRegistrationFailure)
        failure.repeatedInstance
        failure.firstOrigin == stage.take(512) + '#/' + ('x' * 512)
        failure.secondOrigin == 'other.yaml#/'
    }

    def 'a matching Fact type name from a foreign loader cannot select an original Fact'() {
        given:
        def environment = ModelFileLoader.loadYaml(InventoryEnvironment,
            'primary: {endpoints: {pg-main: {host: database.test}}}', 'stages/test.yaml', 'test')
        def bindings = FactBindings.forPackage(environment, 'orders', null, 'stages/test.yaml')
        def foreign = new GroovyClassLoader(getClass().classLoader)
        byte[] bytes = InventoryEndpoint.getResourceAsStream('InventoryEndpoint.class').withCloseable { it.bytes }
        Class<?> other = foreign.defineClass(InventoryEndpoint.name, bytes)
        assert other.name == InventoryEndpoint.name && !other.is(InventoryEndpoint)

        when:
        bindings.require('database', 'database', null, other, 'pg-main')

        then:
        def failure = thrown(FactSelectionFailure)
        failure.reason == FactSelectionFailure.Reason.WRONG_TYPE
        failure.actualType == failure.expectedType

        cleanup:
        foreign.close()
    }

    def 'distinct facts with the same key identify both owning groups before selection'() {
        given:
        def environment = ModelFileLoader.loadYaml(InventoryEnvironment, '''
            primary:
              endpoints:
                pg-main: {host: database.test}
            archive:
              endpoints:
                pg-main: {host: archive.test}
            ''', 'stages/test.yaml', 'test')

        when:
        FactBindings.forPackage(environment, 'orders', null, 'stages/test.yaml')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains("Duplicate Fact key 'pg-main'")
        failure.message.contains('stages/test.yaml#/primary/endpoints/pg-main')
        failure.message.contains('stages/test.yaml#/archive/endpoints/pg-main')
    }

    def 'one instance cannot be registered under two keys'() {
        given:
        def instance = InventoryEndpoint.Create.With('pg-main') { host 'database.test' }

        when:
        FactInventory.collect('stages/test.yaml', [
            FactEntry.model('pg-main', instance, ['primary']),
            FactEntry.model('pg-alias', instance, ['alias'])
        ])

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Fact instance registered twice')
        failure.message.contains('stages/test.yaml#/primary')
        failure.message.contains('stages/test.yaml#/alias')
    }
}

@DSL
class InventoryEnvironment extends Environment {
    InventoryEndpoints primary
    InventoryEndpoints archive
    InventoryArchivePolicy archivePolicy
    Integer applied = 0
    Integer completions = 0

    @PostApply
    void countApply() { applied = applied + 1 }

    @PostTree
    void countCompletion() { completions = completions + 1 }

    @Validate
    void archivePolicyReferencesInlineFact() {
        if (archivePolicy != null) assert facts[archivePolicy.databaseKey].is(primary.endpoints[archivePolicy.databaseKey])
    }

    @Override
    protected Map<String, FactProvider> factGroups() {
        [primary: primary, archive: archive]
    }
}

@DSL
class InventoryEndpoints implements FactProvider {
    Map<String, InventoryEndpoint> endpoints

    @Override
    Iterable<FactEntry> factEntries() {
        endpoints.collect { key, fact -> FactEntry.named(key, fact, ['endpoints', key], InventoryEndpoint) }
    }
}

@DSL
class InventoryEndpoint extends Fact {
    @Key String inventoryKey
    String host
}


@DSL
class InventoryArchivePolicy {
    String databaseKey
}
