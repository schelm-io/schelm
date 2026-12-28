// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Key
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
            new FactEntry('pg-main', instance, ['primary']),
            new FactEntry('pg-alias', instance, ['alias'])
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
        endpoints.collect { key, fact -> new FactEntry(key, fact, ['endpoints', key]) }
    }
}

@DSL
class InventoryEndpoint extends Fact {
    @Key String inventoryKey
    String host
}
