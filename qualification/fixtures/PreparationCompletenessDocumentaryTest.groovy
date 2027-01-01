// SPDX-License-Identifier: Apache-2.0
package io.schelm.qualification

import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.FactAssignments
import io.schelm.api.FactEntry
import io.schelm.api.FactInventory
import io.schelm.api.ModelFileLoader
import io.schelm.distribution.PackageResolver
import io.schelm.runtime.OperationsModels
import io.schelm.runtime.OperationsSources
import io.schelm.runtime.PreparationCompleteness
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

import static io.schelm.runtime.PreparationCompleteness.Status.*
import static io.schelm.runtime.PreparationCompleteness.Mode.ASSIGNMENT

@Tag('documentary')
@Issue('https://github.com/schelm-io/schelm/issues/124')
class PreparationCompletenessDocumentaryTest extends Specification {
    @TempDir Path scratch

    @See([
        'https://github.com/schelm-io/schelm/blob/main/docs/adopter-journey/database-publications.md#inspect-selected-preparation',
        'https://github.com/schelm-io/schelm/blob/main/modules/runtime/README.md#inspect-selected-operations'
    ])
    def 'Inspect compiled Orders and Records inputs before delivering any originals'() {
        given: 'the locked, independently sealed Application, Supplier, contract and Operations artifacts'
        def checkout = Path.of(System.getProperty('schelm.checkout'))
        def version = System.getProperty('schelm.ordersVersion')
        def products = admit(checkout, 'platform',
            new PackageResolver.Selection('orders', version, "packages/orders-package-${version}.zip"),
            new PackageResolver.Selection('standard-ops', '1.0', 'packages/a1-package-1.0.zip'))
        def appPackage = products.application().product()
        def operator = products.operations().product()
        def loader = new URLClassLoader((appPackage.jars() + operator.jars()).collect { it.toURI().toURL() } as URL[],
            PreparationCompleteness.class.classLoader)
        def appType = appPackage.metadata().rootType('application', Application, loader)
        def environmentType = operator.metadata().rootType('environment', Environment, loader)
        def stage = 'stages/test.yaml'
        def app = ModelFileLoader.load(appType, checkout.resolve('models/orders.yaml').toFile())
        def environment = ModelFileLoader.loadKeyed(environmentType, checkout.resolve(stage).toFile(), 'test', loader)
        def runtimeInventory = environment.factInventory(stage)
        def operationsSources = new OperationsSources(checkout.resolve(stage).toFile(), null, [], [])
        def deliveries = []

        when: 'the same selected declarations are inspected without Model input or constructor execution'
        System.setProperty('schelm.qualify.noSelectedConstruction', 'true')
        def plan = PreparationCompleteness.admit(appPackage, operator, loader)
        def declarations = roles(plan.declarations('test'))

        then:
        declarations.database.declaration().prose() == 'PostgreSQL storage for completed orders.'
        declarations.auxiliary.declaration().prose() == null
        declarations['records.audit'].declaration().prose() == 'Storage selected by this Records integration.'
        declarations['records.audit'].declaration().id().declaration() ==
            declarations['primaryRecords.audit'].declaration().id().declaration()
        declarations['records.audit'].declaration().id().occurrence() !=
            declarations['primaryRecords.audit'].declaration().id().occurrence()
        def member = declarations['records.audit'].declaration().id().occurrence().viewJar()
        member.path() == 'lib/records-supplier-2.0.jar'
        member.sha256() == appPackage.memberDigests()[member.path()]
        def javaDatabase = declarations['recordsSelection.database'].declaration()
        javaDatabase.prose() == 'Database selected by the primary Records Model.'
        javaDatabase.id().declaration().member() == '<init>(io.schelm.api.KafkaFacts,records.AuditFacts)#database'
        javaDatabase.id().occurrence().viewJar() == member
        declarations['recordsSelection.auxiliary'].declaration().prose() == null
        def packageSha = declarations.database.declaration().id().occurrence().application().archiveSha256()
        packageSha ==~ /[0-9a-f]{64}/
        checkout.resolve(products.application().lock()).toFile().text.readLines().contains("application.sha256=$packageSha".toString())
        declarations.values()*.status().toSet() == [PENDING] as Set
        deliveries.empty

        when: 'the two separately completed YAML Models are available'
        def inventory = OperationsModels.inspectInventory(operator, operationsSources, checkout, 'test', loader)
        def result = plan.inspect('test', app, inventory, null)
        def rows = roles(result)
        def withoutApplication = roles(plan.inspect('test', null, inventory, null))
        def primary = result.inventory().facts().find { it.handle() == 'primary' }

        then:
        result.problems().empty
        result.imperativeDemand() == PreparationCompleteness.ImperativeDemand.UNASSESSED
        result.sources().size() == 3
        rows.database.status() == SATISFIED
        rows.database.sourceOrigin() != null
        rows.database.evaluatedKey() == null
        rows.database.resolution().matchedKey() == 'orders.database'
        rows['records.audit'].resolution().matchedKey() == 'orders.audit'
        rows['records.audit'].evaluatedKey() == 'orders.audit'
        rows['records.audit'].sourceOrigin() != null
        rows['records.audit'].resolution().publicationOrigin() == 'stages/test.yaml#/inventory/databases/audit'
        rows['records.audit'].sourceOrigin() != rows['primaryRecords.audit'].sourceOrigin()
        rows.database.declaration().contract().member().path() == 'lib/records-contract-1.0.jar'
        primary.aliases()*.key() == ['orders.database', 'billing.database']
        result.inventory().facts().count { it.description() == 'Central PostgreSQL instance' } == 1
        withoutApplication.database.status() == SATISFIED
        withoutApplication['records.audit'].status() == PENDING
        !PreparationCompleteness.inventoryOnly('test', operator, inventory).applicationScopeAvailable()
        deliveries.empty

        when: 'the nominated child is absent from an otherwise completed Application'
        def input = ModelFileLoader.readYaml(checkout.resolve('models/orders.yaml').toFile())
        input.remove('primaryRecords')
        def missingChild = ModelFileLoader.fromMap(appType, input, 'models/orders.yaml', null)
        def noChild = roles(plan.inspect('test', missingChild, inventory, null))
        def childAssignments = ModelFileLoader.loadYaml(FactAssignments,
            'roles: {recordsSelection.database: primary, primaryRecords.audit: primary}', 'assignments/test.yaml', 'orders')
        def withAssignedRoles = plan.inspect('test', missingChild, inventory, childAssignments, 'assignments/test.yaml')
        def assignedRoles = roles(withAssignedRoles)

        then:
        noChild['recordsSelection.auxiliary'].status() == SATISFIED
        noChild['recordsSelection.auxiliary'].declaration().id().occurrence().sourceMember() == 'primaryRecords'
        noChild['recordsSelection.auxiliary'].resolution().matchedKey() == 'unrelated'
        noChild['recordsSelection.auxiliary'].sourceOrigin() == null
        noChild['recordsSelection.auxiliary'].evaluatedKey() == null
        noChild['recordsSelection.database'].status() == PENDING
        assignedRoles['recordsSelection.database'].status() == SATISFIED
        assignedRoles['recordsSelection.database'].resolution().mode() == ASSIGNMENT
        assignedRoles['recordsSelection.database'].sourceOrigin() == null
        assignedRoles['recordsSelection.database'].evaluatedKey() == null
        assignedRoles['primaryRecords.audit'].status() == SATISFIED
        withAssignedRoles.sources().find { it.id().occurrence().mount() == 'primaryRecords' }.status() == PENDING

        when:
        plan.constructSelected(missingChild, environment, childAssignments, stage, 'assignments/test.yaml', deliveries::add)

        then:
        def missingSource = thrown(IllegalArgumentException)
        missingSource.message.contains("source 'primaryRecords': completed Model is missing")
        deliveries.empty

        when: 'the selected Operations files include an inline Fact whose publication cannot be evaluated'
        def partialStage = Files.writeString(scratch.resolve('test.yaml'),
            Files.readString(checkout.resolve(stage)) + '\npending: {host: other.internal}\n')
        def selection = new OperationsSources(partialStage.toFile(), null, [], [])
        def partial = OperationsModels.inspectInventory(operator, selection, scratch, 'test', loader)
        def assigned = ModelFileLoader.loadYaml(FactAssignments, 'roles: {database: primary}', 'assignments/test.yaml', 'orders')
        def uncertainTarget = ModelFileLoader.loadYaml(FactAssignments,
            'roles: {database: pending}', 'assignments/test.yaml', 'orders')
        def open = plan.inspect('test', app, partial, null)
        def remapped = plan.inspect('test', app, partial, assigned, 'assignments/test.yaml')
        def db = roles(remapped).database
        def unresolvedAssignment = roles(plan.inspect('test', app, partial, uncertainTarget, 'assignments/test.yaml')).database

        then:
        roles(open).database.status() == PENDING
        remapped.inventory().status() == PreparationCompleteness.InventoryStatus.PENDING
        remapped.inventory().pending()*.origin() == ['test.yaml#/pending']
        db.status() == SATISFIED
        db.evaluatedKey() == null
        db.resolution().mode() == ASSIGNMENT
        db.resolution().matchedKey() == null
        db.resolution().eligibleAliases() == ['billing.database', 'orders.database']
        db.assignment().member() == '/roles/database'
        db.assignment().origin().contains('assignments/test.yaml')
        unresolvedAssignment.status() == PENDING
        unresolvedAssignment.assignment().handle() == 'pending'
        unresolvedAssignment.resolution() == null

        when: 'the assignment is available before the inventory, or the stage replaces an original'
        def dynamicAssignment = ModelFileLoader.loadYaml(FactAssignments,
            'roles: {records.audit: primary}', 'assignments/test.yaml', 'orders')
        def withoutInventory = plan.inspect('test', app, null, dynamicAssignment, 'assignments/test.yaml')
        def replacement = ModelFileLoader.loadYaml(inventory.facts.primary.getClass(),
            'host: primary.prod.internal\nkeys: [orders.database]', 'inventory/prod.yaml', 'primary')
        def collector = FactInventory.Collector.forInspection(false)
            .shared('inventory/base.yaml', [FactEntry.model('primary', inventory.facts.primary, [])])
        collector.stage('inventory/prod.yaml', [FactEntry.model('primary', replacement, [])], ['primary'],
            null, 'ops.schelm.yaml', ['stages', 'prod', 'fragments', '0', 'replaces'])
        def replaced = roles(plan.inspect('prod', app, collector.finish(), assigned)).database

        then:
        roles(withoutInventory)['records.audit'].status() == PENDING
        roles(withoutInventory)['records.audit'].assignment().handle() == 'primary'
        roles(withoutInventory)['records.audit'].evaluatedKey() == null
        withoutInventory.sources()*.status().toSet() == [SATISFIED] as Set
        replaced.resolution().factOrigin() == 'inventory/prod.yaml#/'
        replaced.resolution().replacedOrigin() == 'inventory/base.yaml#/'
        replaced.resolution().replacementDeclaration() == 'ops.schelm.yaml#/stages/prod/fragments/0/replaces/0'

        when: 'the assignment document also names roles outside the selected declarations'
        def additional = ModelFileLoader.loadYaml(FactAssignments,
            'roles: {recrods.audit: audit, database: primary, dedicatedArchive: audit}', 'assignments/test.yaml', 'orders')
        def unverified = plan.inspect('test', app, inventory, additional, 'assignments/test.yaml')

        then:
        unverified.imperativeDemand() == PreparationCompleteness.ImperativeDemand.UNASSESSED
        unverified.problems().empty
        roles(unverified).database.assignment().handle() == 'primary'
        unverified.unverifiedAssignments() == ['dedicatedArchive', 'recrods.audit'].collect { role ->
            new PreparationCompleteness.UnverifiedAssignment(role,
                new PreparationCompleteness.Assignment('audit', 'assignments/test.yaml', "/roles/${role}".toString()),
                PreparationCompleteness.AssignmentStatus.UNVERIFIED)
        }

        when: 'an assignment is incompatible, a key is missing, or a duplicate is known'
        def wrong = ModelFileLoader.loadYaml(FactAssignments, 'roles: {database: unrelated}', 'assignments/test.yaml', 'orders')
        def primaryEntry = FactEntry.model('primary', inventory.facts.primary, [])
        def sparse = FactInventory.Collector.forInspection(false).shared(stage, [primaryEntry]).finish()
        def duplicate = ModelFileLoader.loadYaml(inventory.facts.primary.getClass(),
            'host: duplicate.internal\nkeys: [orders.database]', 'inventory/duplicate.yaml', 'duplicate')
        def conflicting = FactInventory.Collector.forInspection(false).shared(stage, [primaryEntry])
            .shared('inventory/duplicate.yaml', [FactEntry.model('duplicate', duplicate, [])]).finish()
        def conflict = plan.inspect('test', app, conflicting, null)
        def assignedConflict = plan.inspect('test', app, conflicting, assigned)
        def assignedSecond = ModelFileLoader.loadYaml(FactAssignments,
            'roles: {database: duplicate}', 'assignments/test.yaml', 'orders')

        then:
        roles(plan.inspect('test', app, inventory, wrong)).database.status() == INCOMPATIBLE
        roles(plan.inspect('test', app, sparse, null))['records.audit'].status() == MISSING
        roles(conflict).database.status() == CONFLICTING
        conflict.inventory().status() == PreparationCompleteness.InventoryStatus.CONFLICTING
        conflict.inventory().conflicts().size() == 1
        roles(assignedConflict).database.status() == SATISFIED
        roles(plan.inspect('test', app, conflicting, assignedSecond)).database.resolution().handle() == 'duplicate'

        when: 'the real constructor phase fails prebinding and then succeeds with complete inputs'
        def inspectionEnvironment = ModelFileLoader.loadKeyed(environmentType, checkout.resolve(stage).toFile(), 'test',
            loader, [externalFacts: conflicting])
        try {
            plan.constructSelected(app, inspectionEnvironment, null, stage, null, deliveries::add)
            assert false : 'The inspection inventory must never be accepted for preparation'
        } catch (IllegalArgumentException failure) {
            assert failure.message.contains('inspection inventory')
        }
        try {
            plan.constructSelected(app, environment, wrong, stage, 'assignments/test.yaml', deliveries::add)
            assert false : 'The incompatible role must fail before any constructor'
        } catch (io.schelm.api.FactSelectionFailure failure) {
            assert failure.reason == io.schelm.api.FactSelectionFailure.Reason.WRONG_TYPE
        }
        def preboundOnly = deliveries.isEmpty()
        System.clearProperty('schelm.qualify.noSelectedConstruction')
        def constructed = plan.constructSelected(app, environment, null, stage, null, deliveries::add)
        def supplierView = Class.forName('records.supplier.RecordsView', false, loader)

        then:
        preboundOnly
        constructed.view(supplierView, 'records').audit.is(runtimeInventory.facts.audit)
        constructed.view(supplierView, 'records').source.is(app.records)
        deliveries.find { it.input() == rows.database.declaration().id() }.fact() == rows.database.resolution()
        deliveries.find { it.input() == rows['records.audit'].declaration().id() }.fact() == rows['records.audit'].resolution()
        deliveries.count { it.fact() == null } == 3

        when: 'an otherwise usable inventory comes from a second class space'
        def foreignLoader = new URLClassLoader(loader.URLs, PreparationCompleteness.class.classLoader)
        def foreignType = Class.forName(inventory.facts.primary.getClass().name, false, foreignLoader)
        def foreignPrimary = ModelFileLoader.loadYaml(foreignType, 'host: other.internal\nkeys: [orders.database]',
            'inventory/foreign.yaml', 'foreign-primary')
        def foreignInventory = FactInventory.collect('inventory/foreign.yaml', [FactEntry.model('foreign-primary', foreignPrimary, [])])
        def foreign = plan.inspect('test', app, foreignInventory, null)
        def foreignEnvironment = ModelFileLoader.loadKeyed(environmentType, checkout.resolve(stage).toFile(), 'test',
            loader, [externalFacts: foreignInventory])
        deliveries.clear()
        plan.constructSelected(app, foreignEnvironment, null, stage, null, deliveries::add)

        then:
        def rejection = thrown(IllegalArgumentException)
        rejection.message.contains('outside the admitted Operations artifacts')
        foreign.inventory().status() == PreparationCompleteness.InventoryStatus.INVALID
        foreign.problems()*.subject() == ['foreign-primary']
        deliveries.empty

        cleanup:
        System.clearProperty('schelm.qualify.noSelectedConstruction')
        foreignLoader?.close()
        loader?.close()
    }

    @See([
        'https://github.com/schelm-io/schelm/blob/main/docs/adopter-journey/database-publications.md#inspect-and-render-the-selected-stage',
        'https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#inspect-a-deployments-declared-operations'
    ])
    @Issue('https://github.com/schelm-io/schelm/issues/138')
    def 'Bind two Records occurrences to stock Operations YAML'() {
        given: 'the locked stock reference Operator and the independently built Orders Package'
        def checkout = Path.of(System.getProperty('schelm.stockCheckout'))
        def version = System.getProperty('schelm.stockOrdersVersion')
        def products = admit(checkout, 'platform',
            new PackageResolver.Selection('orders', version, "packages/orders-package-${version}.zip"),
            new PackageResolver.Selection('reference-ops', '0.1.0-SNAPSHOT', 'packages/ops-package-0.1.0-SNAPSHOT.zip'))
        def appPackage = products.application().product()
        def operator = products.operations().product()
        def loader = new URLClassLoader((appPackage.jars() + operator.jars()).collect { it.toURI().toURL() } as URL[],
            PreparationCompleteness.class.classLoader)
        def appType = appPackage.metadata().rootType('application', Application, loader)
        def app = ModelFileLoader.load(appType, checkout.resolve('models/orders.yaml').toFile())
        def primary = new OperationsSources.Fragment(checkout.resolve('inventory/primary.database.yaml').toFile(),
            'postgres', 'pg-main', [])
        def archive = new OperationsSources.Fragment(checkout.resolve('inventory/archive.database.yaml').toFile(),
            'postgres', 'pg-archive', [])
        def stage = checkout.resolve('stages/common.yaml').toFile()
        def sources = new OperationsSources(stage, null, [primary, archive], [])

        when:
        def plan = PreparationCompleteness.admit(appPackage, operator, loader)
        def inventory = OperationsModels.inspectInventory(operator, sources, checkout, 'test', loader)
        def result = plan.inspect('test', app, inventory, null)
        def rows = roles(result)

        then:
        result.assessment() == PreparationCompleteness.Assessment.SATISFIED
        result.jointPreparation() == PreparationCompleteness.ExecutionAssessment.UNASSESSED
        rows['records.audit'].resolution().handle() == 'pg-archive'
        rows['primaryRecords.audit'].resolution().handle() == 'pg-main'
        rows['records.audit'].declaration().prose() == 'Storage selected by this Records integration.'
        rows['records.audit'].declaration().id().declaration() == rows['primaryRecords.audit'].declaration().id().declaration()
        rows['records.audit'].sourceOrigin() != rows['primaryRecords.audit'].sourceOrigin()
        roles(plan.inspect('test', null, inventory, null))['records.audit'].status() == PENDING
        result.inventory().facts().find { it.handle() == 'pg-main' }.aliases()*.key() == ['orders.database', 'billing.database']

        when: 'Prod replaces the primary original'
        def replacement = new OperationsSources.Fragment(checkout.resolve('inventory/primary-prod.database.yaml').toFile(),
            'postgres', 'pg-main', ['pg-main'])
        def dedicated = new OperationsSources.Fragment(checkout.resolve('inventory/dedicated.database.yaml').toFile(),
            'postgres', 'pg-dedicated', [])
        def prodSources = new OperationsSources(stage, null, [primary, archive], [replacement, dedicated])
        def prodInventory = OperationsModels.inspectInventory(operator, prodSources, checkout, 'prod', loader)
        def prod = plan.inspect('prod', app, prodInventory, null)

        then:
        prod.inventory().facts().find { it.handle() == 'pg-main' }.aliases()*.key() == ['orders.database']
        roles(prod)['records.audit'].resolution().factOrigin() == rows['records.audit'].resolution().factOrigin()

        and: 'the archive launcher rendered both independently bound endpoints'
        def config = ModelFileLoader.readYaml(checkout.resolve('published/orders/test/application.yaml').toFile())
        config.kind == 'ConfigMap'
        config.metadata.name == 'orders'
        config.data == [archiveHost: 'archive.test.internal', primaryHost: 'primary.test.internal']

        cleanup:
        loader?.close()
    }

    @See('https://github.com/schelm-io/schelm/blob/main/docs/adopter-journey/database-publications.md#inspect-selected-preparation')
    def 'Report assignments supplied to trivial preparation'() {
        given:
        def checkout = Path.of(System.getProperty('schelm.checkout')).resolveSibling('zero-consumers')
        def version = System.getProperty('schelm.ordersVersion')
        def products = admit(checkout, 'platform',
            new PackageResolver.Selection('orders', version, "packages/inventory-only-package-${version}.zip"),
            new PackageResolver.Selection('team-ops', '1.0', 'packages/b1-package-1.0.zip'))
        def appPackage = products.application().product()
        def operator = products.operations().product()
        def loader = new URLClassLoader((appPackage.jars() + operator.jars()).collect { it.toURI().toURL() } as URL[],
            PreparationCompleteness.class.classLoader)
        def path = 'assignments/orders-test.yaml'
        def assignments = ModelFileLoader.loadKeyed(FactAssignments, checkout.resolve(path).toFile(), 'orders', loader)

        when:
        def report = PreparationCompleteness.admit(appPackage, operator, loader).inspect('test', null, null, assignments, path)

        then:
        report.bindings().empty
        report.unverifiedAssignments()*.role() == ['database', 'records.audit']
        report.problems()*.reason() == ['Trivial preparation cannot consume Fact assignments']

        cleanup:
        loader?.close()
    }

    private static Map roles(PreparationCompleteness.Report result) {
        result.bindings().collectEntries { [(it.declaration().role()): it] }
    }
    private static PackageResolver.Admission admit(Path checkout, String context, PackageResolver.Selection application,
                                                    PackageResolver.Selection operator) {
        def app = new PackageResolver.PackagePin(application, null, checkout.resolve('locks/test/deployments/orders.lock'), 'orders', null)
        def ops = new PackageResolver.PackagePin(operator, null, checkout.resolve("locks/test/operations/${context}.lock"), context, 'default')
        PackageResolver.admit(checkout, 'test', PackageResolver.LockPolicy.OPTIONAL, app, ops,
            PackageResolver.AdmissionAction.REPLAY, null, null)
    }

}
