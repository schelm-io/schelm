// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import groovy.yaml.YamlSlurper
import io.schelm.api.FactEntry
import io.schelm.api.FactInventory
import io.schelm.api.ModelFileLoader
import io.schelm.ops.OpsEnvironment
import io.schelm.ops.ReferencePostgres
import io.schelm.runtime.PreparationCompleteness
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag

@Tag('documentary')
@Issue('https://github.com/schelm-io/schelm/issues/124')
@See('https://github.com/schelm-io/schelm/blob/main/docs/adopter-journey/database-publications.md#render-orders-with-yaml-databases')
class DatabasePublicationsDocumentaryTest extends Specification {
    def 'Order renders the endpoint from a YAML database publication'() {
        given:
        def database = ModelFileLoader.loadYaml(ReferencePostgres, '''
            keys: [database, billing.database]
            description: Central PostgreSQL instance
            host: pg-main.internal
            port: 5432
            ''', 'inventory/main.database.yaml', null)
        def audit = ModelFileLoader.loadYaml(ReferencePostgres, '''
            keys: [auditDatabase]
            host: pg-audit.internal
            port: 5432
            ''', 'inventory/audit.database.yaml', null)
        def inventory = new FactInventory.Collector()
            .shared('inventory/main.database.yaml', [FactEntry.model('pg-main', database, [])])
            .shared('inventory/audit.database.yaml', [FactEntry.model('pg-audit', audit, [])])
            .finish()
        def stage = ModelFileLoader.readYaml(ReferenceInputs.source('environment-model', 'test.yaml'))
        stage.remove('database')
        stage.remove('auditDatabase')
        def selected = ModelFileLoader.fromMap(OpsEnvironment, stage, 'stages/test.yaml', 'test', [externalFacts: inventory])
        def application = ReferenceInputs.application('order')

        when:
        String yaml = ReferenceInputs.rendered('order', selected, application)
        Map orderConfigMap = yaml.split('(?m)^---$').findResults { document ->
            document.isBlank() ? null : new YamlSlurper().parseText(document)
        }.find { it.kind == 'ConfigMap' }

        then:
        selected.externalFacts.facts['pg-main'].is(database)
        def purpose = PreparationCompleteness.inventoryOnly('test', null, inventory).inventory().facts()
            .find { it.handle() == 'pg-main' }
        purpose.description() == 'Central PostgreSQL instance'
        purpose.aliases()*.key() == ['database', 'billing.database']
        new YamlSlurper().parseText(orderConfigMap.data['application.yaml']).order.database ==
            [host: 'pg-main.internal', port: 5432]
    }
}
