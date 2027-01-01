// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import groovy.json.JsonSlurper
import groovyjarjarasm.asm.AnnotationVisitor
import groovyjarjarasm.asm.ClassReader
import groovyjarjarasm.asm.ClassVisitor
import groovyjarjarasm.asm.ClassWriter
import groovyjarjarasm.asm.Opcodes
import io.schelm.api.ModelFileLoader
import io.schelm.cli.invocation.OpsInvocation
import io.schelm.runtime.OperationsInspection
import io.schelm.targets.yaml.ManifestYaml
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import java.util.jar.JarOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class OperationsInspectionSpec extends Specification {
    private static final String APP_JAR = 'lib/application.jar'
    private static final String OPERATOR_JAR = 'lib/operator.jar'
    private static final String CONTRACT_JAR = 'lib/endpoint-1.jar'
    private static final String APP_ZIP = 'packages/orders.zip'
    private static final String OPERATOR_ZIP = 'packages/platform.zip'
    private static final String APPLICATION = 'models/orders.yaml'
    private static final String PROJECT = 'ops/ops.schelm.yaml'
    private static final String ENVIRONMENT = 'ops/environment.yaml'
    private static final String CATALOG = 'models/catalog.yaml'
    private static final String ASSIGNMENT = 'models/roles.yaml'

    @TempDir Path checkout

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#inspect-a-deployments-declared-operations')
    @Issue('https://github.com/schelm-io/schelm/issues/138')
    def 'inspect admitted Orders from a finished pair and keep mixed proof and exact binding identity'() {
        given:
        configure()
        assert invoke('resolve', '--operations', 'default', '-s', 'test', '--write-lock', '-st').status == 0
        assert invoke('resolve', '--deployment', 'orders', '-s', 'test', '-st').status == 0

        when:
        def text = call(['ops', 'inspect', checkout.resolve('schelm.yaml').toString(), '-s', 'test'])
        def json = invoke('ops', 'inspect', '--deployment', 'orders', '-s', 'test', '--format', 'json')
        def direct = callableInspection()
        def report = jsonObject(json)
        def rows = report.bindings.collectEntries { [(it.role): it] }

        then:
        text.status == 0
        text.out.contains('Operations default')
        text.out.contains('Declared scope  satisfied · 3/3 mounted roles · 2/2 Model inputs · 0 unverified assignments')
        text.out.contains('satisfied  database  inspection.contract.Endpoint')
        text.out.contains('databaseKey = inventory.alias → primary')
        text.out.contains('Joint preparation and checks  unassessed')
        text.out.contains('Imperative demand  unassessed')
        text.out.contains('Rendering  unassessed')
        json.status == 0
        direct.status == ExitStatus.SUCCESS
        direct.out == json.out
        json.err.empty
        report.schemaVersion == 1
        report.scope.deploymentId == 'orders'
        report.scope.descriptor == 'schelm.yaml'
        report.scope.policySource == 'schelm-repo.yaml'
        report.scope.application.modelFile == APPLICATION
        report.scope.application.defaultsMode == 'unscoped'
        report.scope.application.scopeLineage == []
        report.scope.operations.projectSource == PROJECT
        report.scope.operationsProfile == 'default'
        report.scope.operations.environmentFile == ENVIRONMENT
        report.scope.stage == 'test'
        !report.scope.production
        report.scope.lockMode == 'optional'
        report.scope.application.proof == [source: 'verified-local-selection', lockPath: null]
        report.scope.operations.proof == [source: 'verified-lock', lockPath: 'locks/test/operations/default.lock']
        report.scope.application.archiveSha256 == digest(Files.readAllBytes(checkout.resolve(APP_ZIP)))
        report.scope.operations.archiveSha256 == digest(Files.readAllBytes(checkout.resolve(OPERATOR_ZIP)))
        report.scope.application.descriptorSha256 == memberDigest(APP_ZIP, 'package.yaml')
        report.scope.operations.descriptorSha256 == memberDigest(OPERATOR_ZIP, 'package.yaml')
        report.declaredSelection.status == 'satisfied'
        report.jointPreparation == report.imperativeDemand && report.imperativeDemand == report.rendering
        report.rendering == 'unassessed'
        rows.keySet().toList() == ['archive.endpoint', 'current.endpoint', 'database']
        rows.database.evaluatedKey == 'inventory.alias'
        rows.database.resolution.handle == 'primary'
        rows.database.resolution.matchedKey == 'inventory.alias'
        rows.database.contract.member == [path: CONTRACT_JAR, sha256: memberDigest(OPERATOR_ZIP, CONTRACT_JAR)]
        rows['archive.endpoint'].declaration == rows['current.endpoint'].declaration
        rows['archive.endpoint'].occurrence != rows['current.endpoint'].occurrence
        rows.database.declaration.jarSha256 == memberDigest(APP_ZIP, APP_JAR)
        report.occurrences.find { it.mount == 'current' }.sourceMember == 'records'
        report.occurrences.find { it.mount == 'current' }.viewJar.sha256 == memberDigest(APP_ZIP, APP_JAR)
        report.sources.every { it.status == 'satisfied' && it.constructionPath?.startsWith('$/') }
        report.inventory.originals*.handle == ['primary']
        report.inventory.originals.first().aliases*.key == ['inventory.alias', 'inventory.primary']
        report.inventory.originals.first().origin.startsWith(ENVIRONMENT + '#/')
        !json.out.contains(checkout.toString())

        and: 'the default deployment and active stage resolve to the same evidence'
        invoke('ops', 'inspect', '--format', 'json').out == json.out
        call(['-q', 'ops', 'inspect', '--checkout', checkout.toString(), '--format', 'json']).out == json.out

        and: 'ordinary render succeeds with the original LINK context and the same scope'
        invoke('render', '-s', 'test', '-o', checkout.resolve('output').toString()).status == 0
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#grouping-deployments-with-scopes')
    @Issue('https://github.com/schelm-io/schelm/issues/147')
    def 'grouping-only membership leaves #suffix Application completion and assessment unchanged'() {
        given:
        configure()
        if (suffix == 'groovy') {
            write('schelm.yaml', Files.readString(checkout.resolve('schelm.yaml')).replace(APPLICATION, 'models/orders.groovy'))
            write('models/orders.groovy', "version '1'\nrecords { label 'current' }\n")
        }
        resolveTest()
        def events = []
        def trace = new Handler() {
            @Override void publish(LogRecord record) { events.add(record.message) }
            @Override void flush() {}
            @Override void close() {}
        }
        def logger = Logger.getLogger('schelm.inspection.fixture')
        logger.addHandler(trace)
        def original = invoke('ops', 'inspect', '--format', 'json')
        assert original.status == 0 : original.err
        def originalReport = jsonObject(original)
        assert events.count('application') == 1
        events.clear()

        and:
        Path catalog = checkout.resolve('schelm-repo.yaml')
        def grouped = ModelFileLoader.readYaml(catalog.toFile())
        grouped.deployments.orders.scope = 'orders'
        grouped.scopes = [orders: [parent: 'fulfillment'], fulfillment: [:]]
        Files.writeString(catalog, ManifestYaml.dump(grouped))

        expect:
        def inspected = invoke('ops', 'inspect', '--format', 'json')
        inspected.status == 0
        def groupedReport = jsonObject(inspected)
        groupedReport.declaredSelection == originalReport.declaredSelection
        groupedReport.scope.application.defaultsMode == 'grouping-only'
        groupedReport.scope.application.scopeLineage == [
            [id: 'fulfillment', defaultsFile: null], [id: 'orders', defaultsFile: null]]
        events.count('application') == 1
        invoke('ops', 'inspect').out.contains('Application scope  grouping-only · fulfillment → orders')

        when:
        events.clear()
        def rendered = invoke('render', '-o', checkout.resolve('output').toString())

        then:
        rendered.status == 0
        events.count('application') == 1

        when:
        events.clear()
        write('defaults.yaml', '{}\n')
        grouped.scopes.fulfillment.defaults = 'defaults.yaml'
        Files.writeString(catalog, ManifestYaml.dump(grouped))

        then:
        def withRecipe = invoke('ops', 'inspect', '--format', 'json')
        def renderRecipe = invoke('render', '-o', checkout.resolve('output').toString())
        if (suffix == 'yaml') {
            assert withRecipe.status == 0
            def recipeReport = jsonObject(withRecipe)
            assert recipeReport.declaredSelection == originalReport.declaredSelection
            assert recipeReport.scope.application.defaultsMode == 'active'
            assert recipeReport.scope.application.scopeLineage == [
                [id: 'fulfillment', defaultsFile: 'defaults.yaml'], [id: 'orders', defaultsFile: null]]
            assert renderRecipe.status == 0
            assert events.count('application') == 2
            assert invoke('ops', 'inspect').out.contains(
                'Application scope  active · fulfillment (defaults.yaml) → orders')

            events.clear()
            write('defaults.yaml', 'catalog-source: null\n')
            def reserved = [invoke('ops', 'inspect', '--format', 'json'), invoke('render', '-o', '-')]
            assert reserved.every {
                it.status == ExitStatus.MODEL.code() && it.out.empty &&
                    it.err.contains('defaults.yaml#/catalog-source') && it.err.contains('Reserved scoped Application member')
            }
            assert events.empty
        } else {
            assert [withRecipe, renderRecipe].every {
                it.status == ExitStatus.MODEL.code() && it.out.empty &&
                    it.err.contains('Scoped Application sources require .yaml or .yml')
            }
            assert events.empty
        }

        cleanup:
        logger?.removeHandler(trace)

        where:
        suffix << ['yaml', 'groovy']
    }

    def 'invalid Script target admission precedes execution of scoped defaults'() {
        given:
        configure(scriptTarget: 'inspection.application.Records')
        var configuration = ModelFileLoader.readYaml(checkout.resolve('schelm-repo.yaml').toFile())
        configuration.deployments.orders.scope = 'orders'
        configuration.scopes = [orders: [defaults: 'defaults.yaml']]
        write('schelm-repo.yaml', ManifestYaml.dump(configuration))
        write('defaults.yaml', 'observeRecipe: should-not-run\n')
        resolveTest()
        def events = []
        def trace = new Handler() {
            @Override void publish(LogRecord record) { events.add(record.message) }
            @Override void flush() {}
            @Override void close() {}
        }
        def logger = Logger.getLogger('schelm.inspection.fixture')
        logger.addHandler(trace)

        when:
        def rejected = invoke('render', '-o', '-', '-st')

        then:
        [rejected.status, events] == [ExitStatus.PACKAGE.code(), []]
        rejected.err.contains('PACKAGE_LOADING')
        rejected.err.contains('TargetResource')
        rejected.out.empty

        cleanup:
        logger?.removeHandler(trace)
    }

    def 'reject #defect before any scoped callback and preserve the previous output'() {
        given:
        configure(profiledLink: profiled, missingNamingFact: builder)
        configureScopedDefaults()
        if (service != null) write(APPLICATION, service)
        write('published/prior.yaml', 'earlier: publication\n')
        Path publication = checkout.resolve('published/prior.yaml')
        byte[] previous = Files.readAllBytes(publication)
        def events = []
        def trace = recordEvents(events)
        def logger = Logger.getLogger('schelm.inspection.fixture')
        logger.addHandler(trace)

        when:
        def render = invoke('render', '-o', publication.parent.toString(), '-st')
        def inspect = invoke('ops', 'inspect', '--format', 'json', '-st')

        then:
        [render, inspect].every {
            it.status == ExitStatus.MODEL.code() && it.out.empty &&
                it.err.contains('APPLICATION_MODEL') && it.err.contains(diagnostic) && it.err.contains(source)
        }
        events.empty
        Files.readAllBytes(publication) == previous
        Files.list(publication.parent).withCloseable { it.toList() } == [publication]
        Files.readString(checkout.resolve('fulfillment.yaml')) == 'observeRecipe: fulfillment\n'
        service == null || Files.readString(checkout.resolve(APPLICATION)) == service

        cleanup:
        logger?.removeHandler(trace)

        where:
        defect                          | profiled | builder               | service                                         | source                                | diagnostic
        'missing Root naming metadata'  | false    | 'Orders_DSL$Builder'  | null                                            | 'fulfillment.yaml'                    | 'Invalid or incomplete naming metadata'
        'missing Child naming metadata' | false    | 'Records_DSL$Builder' | null                                            | "at '/records'"                       | 'Invalid or incomplete naming metadata'
        'alias in the last source'      | false    | null                  | 'version: "1"\noptional-catalog-source: null\n' | 'models/orders.yaml#/optional-catalog-source' | 'Reserved scoped Application member'
        'profiled LINK without alias'   | true     | null                  | null                                            | 'ProfiledOrders#unaliasedCatalog'     | 'An explicit @Struct.Name is required for profiled LINK'
    }

    def 'keep the original required and #presence optional LINK through one scoped completion'() {
        given:
        configure(optionalCatalog: supplied)
        configureScopedDefaults()
        write(CATALOG, 'databaseKey: inventory.alias\nobserveRootLinks: true\n')
        write(APPLICATION, 'version: "1"\n')
        def events = []
        def trace = recordEvents(events)
        def logger = Logger.getLogger('schelm.inspection.fixture')
        logger.addHandler(trace)

        expect:
        [['render', '-o', checkout.resolve('published').toString()], ['ops', 'inspect', '--format', 'json']].each { command ->
            events.clear()
            def result = invoke(*command)
            assert result.status == 0 : result.err
            def catalogs = events.findAll { it.message == 'data' }.collect { it.parameters[0] }
            assert catalogs.size() == (supplied ? 2 : 1)
            def required = catalogs.find { it.databaseKey == 'inventory.alias' }
            def optional = catalogs.find { it.databaseKey == 'optional' }
            def created = events.findAll { it.message == 'root links' }.collect { it.parameters[0] }
            def completed = events.findAll { it.message == 'application' }.collect { it.parameters[0] }
            assert created == [['inventory.alias', supplied ? 'optional' : null]]
            assert completed.size() == 1
            assert required != null && completed.first().catalog === required
            assert (optional != null) == supplied
            assert completed.first().optionalCatalog === optional
        }

        cleanup:
        logger?.removeHandler(trace)

        where:
        supplied << [true, false]
        presence = supplied ? 'supplied' : 'absent'
    }

    private void configureScopedDefaults() {
        def catalog = ModelFileLoader.readYaml(checkout.resolve('schelm-repo.yaml').toFile())
        catalog.deployments.orders.scope = 'orders'
        catalog.scopes = [fulfillment: [defaults: 'fulfillment.yaml'],
                          orders: [parent: 'fulfillment', defaults: 'orders.yml']]
        write('schelm-repo.yaml', ManifestYaml.dump(catalog))
        write('fulfillment.yaml', 'observeRecipe: fulfillment\n')
        write('orders.yml', 'records: {label: team}\n')
        resolveTest()
    }

    private static Handler recordEvents(List<LogRecord> events) {
        new Handler() {
            @Override void publish(LogRecord record) { events.add(record) }
            @Override void flush() {}
            @Override void close() {}
        }
    }

    def 'scoped admission retains the decoded defaults and service in lineage order'() {
        given:
        configure()
        Path catalog = checkout.resolve('schelm-repo.yaml')
        def grouped = ModelFileLoader.readYaml(catalog.toFile())
        grouped.deployments.orders.scope = 'orders'
        grouped.scopes = [orders: [parent: 'fulfillment', defaults: 'orders.yml'],
                          fulfillment: [defaults: 'fulfillment.yaml']]
        Files.writeString(catalog, ManifestYaml.dump(grouped))
        write('fulfillment.yaml', 'records: {label: common}\n')
        write('orders.yml', '{}\n')
        write(APPLICATION, 'version: "1"\nrecords: {label: service}\n')

        when:
        def selected = CheckoutRepository.select(new GitOpsTarget(checkout, null, null, 'orders', null, null, 'test'), CheckoutRepository.Command.INSPECT).selected()
        def admitted = selected.readScopedApplication()

        then:
        admitted.defaults()*.source() == ['fulfillment.yaml', 'orders.yml'].collect { Path.of(it) }
        admitted.defaults()*.body() == [[records: [label: 'common']], [:]]
        admitted.service().source() == Path.of(APPLICATION)
        admitted.service().body() == [version: '1', records: [label: 'service']]
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#fold-application-defaults')
    @Issue('https://github.com/schelm-io/schelm/issues/147')
    def 'fold fulfillment and Orders defaults before completing the Application in #caller'() {
        given:
        configure()
        Path catalog = checkout.resolve('schelm-repo.yaml')
        def grouped = ModelFileLoader.readYaml(catalog.toFile())
        grouped.deployments.orders.scope = 'orders'
        grouped.scopes = [fulfillment: [defaults: 'fulfillment.yaml'],
                          orders: [parent: 'fulfillment', defaults: 'orders.yml']]
        Files.writeString(catalog, ManifestYaml.dump(grouped))
        write('fulfillment.yaml', 'records: {label: common}\nobserveRecipe: fulfillment\n')
        write('orders.yml', 'records: {label: team}\nobserveRecipe: orders\n')
        write(APPLICATION, 'version: "1"\n')
        resolveTest()

        def events = []
        def trace = new Handler() {
            @Override void publish(LogRecord record) { events.add(record) }
            @Override void flush() {}
            @Override void close() {}
        }
        def logger = Logger.getLogger('schelm.inspection.fixture')
        logger.addHandler(trace)

        when:
        def result = caller == 'render'
            ? invoke('render', '-o', checkout.resolve('output').toString())
            : invoke('ops', 'inspect', '--format', 'json')

        then:
        assert result.status == 0 : result.err
        events.take(2)*.message == ['recipe', 'recipe']
        events.findAll { it.message == 'recipe' }.collect { it.parameters[0] } == ['fulfillment', 'orders']
        def completed = events.findAll { it.message == 'application' }.collect { it.parameters[0] }
        completed.size() == 1
        completed.first().records.label == 'team'
        completed.first().version == '1'
        if (caller == 'inspect') {
            assert jsonObject(result).scope.application.scopeLineage == [
                [id: 'fulfillment', defaultsFile: 'fulfillment.yaml'], [id: 'orders', defaultsFile: 'orders.yml']]
        }

        cleanup:
        logger?.removeHandler(trace)

        where:
        caller << ['render', 'inspect']
    }

    def 'completed report outcome reaches callable streams and the executable with known blockers winning'() {
        given:
        configure(assignments: true)
        write(ENVIRONMENT, 'zone: local\nprimary: {host: primary.test}\npending: {host: pending.test}\n')
        write(APPLICATION, 'version: "1"\n')
        write(ASSIGNMENT, "roles: {database: ${target}, archive.endpoint: primary, current.endpoint: primary, unclaimed: primary}\n")
        resolveTest()

        when:
        def runtime = callableReport()
        def direct = callableInspection()
        def process = executable('ops', 'inspect', '--format', 'json', '-v')
        def json = jsonObject(process)
        def text = invoke('ops', 'inspect')

        then:
        runtime.assessment().name().toLowerCase(Locale.ROOT) == status
        process.status == text.status && text.status == code
        direct.status == callableStatus && direct.status.code() == process.status
        direct.out == process.out
        process.err.contains('Starting selected operation')
        !process.out.contains('Starting selected operation')
        !process.err.contains('computed publication')
        !process.err.contains('preparer constructor')
        !process.err.contains('renderer constructor')
        json.declaredSelection.status == status
        json.inventory.pending.find { it.handle == 'pending' }.key == null
        json.inventory.pending.find { it.handle == 'pending' }.effective
        json.sources*.status == ['pending', 'pending']
        json.unverifiedAssignments == [[role: 'unclaimed', status: 'unverified',
            assignment: [handle: 'primary', origin: ASSIGNMENT, member: '/roles/unclaimed']]]
        json.bindings.find { it.role == 'database' }.status == binding
        json.bindings.find { it.role == 'archive.endpoint' }.resolution.mode == 'assignment'
        json.bindings.find { it.role == 'archive.endpoint' }.resolution.matchedKey == null
        text.out.contains("Declared scope  ${status}")
        text.out.contains('unverified  unclaimed → primary')
        text.out.contains('pending publication pending')
        text.out.contains('Rendering  unassessed')

        where:
        target    | binding     | status       | code | callableStatus
        'primary' | 'satisfied' | 'partial'    | 14   | ExitStatus.PARTIAL
        'absent'  | 'missing'   | 'incomplete' | 13   | ExitStatus.INCOMPLETE
    }

    def 'a zero-declaration report retains both Package proofs and a typed trivial assignment blocker'() {
        given:
        configure(trivial: true, assignments: assigned)
        if (assigned) write(ASSIGNMENT, 'roles: {unexpected: primary}\n')
        resolveTest()

        when:
        def result = invoke('ops', 'inspect', '--format', 'json')
        def report = jsonObject(result)

        then:
        result.status == code
        report.declaredSelection.status == status
        report.bindings.empty && report.sources.empty && report.occurrences.empty
        report.scope.application.id == 'orders'
        report.scope.operations.id == 'platform'
        report.scope.application.archiveSha256 == digest(Files.readAllBytes(checkout.resolve(APP_ZIP)))
        report.scope.operations.archiveSha256 == digest(Files.readAllBytes(checkout.resolve(OPERATOR_ZIP)))
        report.scope.application.proof.source == 'verified-local-selection'
        report.scope.operations.proof.source == 'verified-local-selection'
        report.problems*.code == (assigned ? ['trivial-assignments'] : [])

        where:
        assigned | status       | code
        false    | 'satisfied'  | 0
        true     | 'incomplete' | 13
    }

    def 'JSON retains exact handles across assignment resolution and pending inventory evidence'() {
        given:
        configure(assignments: true)
        String prefix = 'pg-' + ('x' * 512)
        String available = prefix + '-available '
        String waiting = prefix + '-waiting\t\u007f\u200b'
        write(ENVIRONMENT, ManifestYaml.dump([zone: 'local', endpoints: [
            availableHandle: available, available: [host: 'available.test'],
            pendingHandle: waiting, undecided: [host: 'pending.test']
        ]]))
        write(ASSIGNMENT, ManifestYaml.dump([roles: [database: available, extra: waiting]]))
        resolveTest()

        when:
        def result = invoke('ops', 'inspect', '--format', 'json')
        def report = jsonObject(result)
        def role = report.bindings.find { it.role == 'database' }
        def originals = report.inventory.originals.collectEntries { [(it.handle): it] }

        then:
        result.status == 14
        originals.keySet() == [available, waiting] as Set
        role.assignment.handle == available && role.resolution.handle == available
        originals[role.resolution.handle].aliases*.key == ['inventory.alias', 'inventory.primary']
        report.inventory.pending*.handle == [waiting]
        originals[report.inventory.pending.first().handle].concreteType.name == 'inspection.operator.PendingEndpoint'
        report.unverifiedAssignments.first().assignment.handle == waiting
        !result.out.contains('\t') && !result.out.contains('\u007f') && !result.out.contains('\u200b')
        def text = invoke('ops', 'inspect')
        text.status == 14 && text.out.contains('…') && !text.out.contains(prefix)
    }

    def 'JSON retains deep checkout-relative inventory, publication and assignment origins'() {
        given:
        def deep = ['a' * 180, 'b' * 180, 'c' * 180].join('/')
        String environment = "ops/${deep}/environment%#source.yaml"
        String assignment = "models/${deep}/roles.yaml"
        configure(assignments: true, environmentPath: environment, assignmentPath: assignment)
        write(assignment, 'roles: {}\n')
        resolveTest()

        when:
        def result = invoke('ops', 'inspect', '--format', 'json')
        def report = jsonObject(result)
        String expectedOrigin = "ops/${deep}/environment%25%23source.yaml#/primary"

        then:
        result.status == 0
        report.scope.operations.environmentFile == environment
        report.inventory.originals.first().origin == expectedOrigin
        report.inventory.originals.first().aliases*.origin.unique() == [expectedOrigin]
        report.bindings*.resolution*.publicationOrigin.unique() == [expectedOrigin]
        !result.out.contains(checkout.toString())

        when:
        write(assignment, 'roles: {database: primary}\n')
        def assigned = invoke('ops', 'inspect', '--format', 'json')
        def row = jsonObject(assigned).bindings.find { it.role == 'database' }

        then:
        assigned.status == 0
        row.assignment.origin == assignment
        row.assignment.member == '/roles/database'
        row.resolution.publicationOrigin == null
    }

    def 'a file-qualified Groovy construction path leaves only the checkout-relative Model source'() {
        given:
        configure()
        String script = 'models/orders.groovy'
        write(script, "version '1'\nrecords { label 'current' }\n")
        Path descriptor = checkout.resolve('schelm.yaml')
        write('schelm.yaml', Files.readString(descriptor).replace(APPLICATION, script))
        resolveTest()

        when:
        def result = invoke('ops', 'inspect', '--format', 'json')
        def report = jsonObject(result)

        then:
        result.status == 0
        report.scope.application.modelFile == script
        report.sources.size() == 2 && report.sources.every { it.status == 'satisfied' && it.constructionPath == null }
        report.bindings.every { it.constructionPath == null }
        !result.out.contains(checkout.toRealPath().toString())
        !result.out.contains(':file(')
    }

    def 'inspect requires a deployment and independently enforces both required Prod pins'() {
        given:
        configure(activeStage: 'prod')
        assert invoke('resolve', '--operations', 'default', '-s', 'prod', '--write-lock').status == 0
        assert invoke('resolve', '--deployment', 'orders', '-s', 'prod', '--write-lock').status == 0
        def admitted = invoke('ops', 'inspect', '--format', 'json')
        assert admitted.status == 0
        def rejectedStage = invoke('ops', 'inspect', '-s', 'test')
        def rejectedContext = invoke('ops', 'inspect', '--operations', 'default')
        def rejectedPath = call(['ops', 'inspect', checkout.resolve(PROJECT).toString()])
        def missingPath = call(['ops', 'inspect', checkout.resolve('absent.yaml').toString()])

        expect:
        def report = jsonObject(admitted)
        report.scope.production && report.scope.lockMode == 'required'
        report.scope.application.proof == [source: 'verified-lock', lockPath: 'locks/prod/deployments/orders.lock']
        report.scope.operations.proof == [source: 'verified-lock', lockPath: 'locks/prod/operations/default.lock']
        rejectedStage.status == 3 && rejectedStage.out.empty && rejectedStage.err.contains('activeStage')
        rejectedContext.status == 3 && rejectedContext.out.empty
        rejectedPath.status == 3 && rejectedPath.out.empty
        missingPath.status == 4 && missingPath.out.empty

        and:
        for (def proof : [report.scope.application.proof, report.scope.operations.proof]) {
            Path pin = checkout.resolve(proof.lockPath)
            byte[] original = Files.readAllBytes(pin)
            Files.delete(pin)
            try {
                def rejected = invoke('ops', 'inspect', '--format', 'json')
                assert rejected.status == 6 && rejected.out.empty && rejected.err.contains('LOCK')
            } finally {
                Files.write(pin, original)
            }
        }
        invoke('ops', 'inspect', '--format', 'json').out == admitted.out
        invoke('ops', 'validate', '--operations', 'default').status == 0

        when: 'an applicable pin differs from the selected version'
        Path pin = checkout.resolve(report.scope.application.proof.lockPath)
        String original = Files.readString(pin)
        Files.writeString(pin, original.replace('application.version=1', 'application.version=2'))
        def stale = invoke('ops', 'inspect', '--format', 'json')
        Files.writeString(pin, original)

        then:
        stale.status == 6 && stale.out.empty && stale.err.contains('LOCK')
    }

    def 'a completed inspection retains both origins of inventory conflicts'() {
        given:
        configure()
        write(ENVIRONMENT, 'zone: local\nprimary: {host: primary.test}\nduplicate: {host: duplicate.test}\n')
        resolveTest()

        when:
        def result = invoke('ops', 'inspect', '--format', 'json')
        def report = jsonObject(result)

        then:
        result.status == 13
        report.declaredSelection.status == 'incomplete'
        report.intrinsicOperations.inventory == 'conflicting'
        report.inventory.conflicts*.key == ['inventory.alias', 'inventory.primary']
        report.inventory.conflicts.every {
            it.effective && [it.firstOrigin, it.secondOrigin].toSet() ==
                [ENVIRONMENT + '#/primary', ENVIRONMENT + '#/duplicate'].toSet()
        }
        invoke('ops', 'validate').status == 5
    }

    def 'app-authored assignments use the shared repository grant and report the authored origin'() {
        given:
        configure(grant: true)
        write(ASSIGNMENT, 'roles: {database: primary}\n')
        resolveTest()

        when:
        def result = invoke('ops', 'inspect', '--format', 'json')
        def assigned = jsonObject(result).bindings.find { it.role == 'database' }

        then:
        result.status == 0
        assigned.assignment == [handle: 'primary', origin: ASSIGNMENT, member: '/roles/database']
        assigned.resolution.mode == 'assignment'

        when:
        def policy = checkout.resolve('schelm-repo.yaml')
        Files.writeString(policy, Files.readString(policy).replace('assignments: true', 'assignments: false'))
        def denied = invoke('ops', 'inspect', '--format', 'json')

        then:
        denied.status == 3 && denied.out.empty && denied.err.contains('assignment denied')
    }

    def 'owned input and Model failures do not produce an assessment'() {
        given:
        configure()
        resolveTest()
        if (content == null) Files.delete(checkout.resolve(source))
        else write(source, content)

        when:
        def result = invoke('ops', 'inspect', '--format', 'json')

        then:
        result.status == code
        result.out.empty
        result.err.contains(phase)

        where:
        source      | content                        | code | phase
        APPLICATION | null                           | 4    | 'MODEL_SOURCES'
        CATALOG     | null                           | 4    | 'DATA_INPUTS'
        CATALOG     | 'databaseKey: [unexpected]\n'  | 5    | 'DATA_INPUTS'
        ENVIRONMENT | 'primary: {host: primary.test}' | 5    | 'ENVIRONMENT_MODEL'
    }

    private void configure(Map options = [:]) {
        String environmentPath = options.environmentPath ?: ENVIRONMENT
        String assignmentPath = options.assignmentPath ?: ASSIGNMENT
        def config = [stages: [test: [production: false], prod: [production: true]],
            activeStage: options.activeStage ?: 'test',
            defaultDeployment: 'orders',
            deployments: [orders: [descriptor: 'schelm.yaml', operationsContext: 'default']],
            operationsProjects: [default: [project: PROJECT]]]
        if (options.assignments) config.deployments.orders.assignments = [test: assignmentPath]
        if (options.grant) config.applicationOperations = [default: [orders: [test: [sourceRoot: 'models', assignments: true]]]]
        write('schelm-repo.yaml', ManifestYaml.dump(config))

        def deployment = [deploymentId: 'orders', applicationPackage: selection('orders', APP_ZIP),
            models: [application: APPLICATION, inputs: [catalog: CATALOG]]]
        if (options.grant) deployment.operationsChanges = [test: [assignments: assignmentPath]]
        if (options.optionalCatalog) {
            deployment.models.inputs.optionalCatalog = 'models/optional-catalog.yaml'
            write('models/optional-catalog.yaml', 'databaseKey: optional\n')
        }
        write('schelm.yaml', ManifestYaml.dump(deployment))
        write(PROJECT, ManifestYaml.dump([profiles: [default: [package: selection('platform', OPERATOR_ZIP)]],
            stages: [test: [environment: environmentPath], prod: [environment: environmentPath]]]))
        write(APPLICATION, 'version: "1"\nrecords: {label: current}\n')
        write(environmentPath, 'zone: local\nprimary: {host: primary.test}\n')
        write(CATALOG, 'databaseKey: inventory.alias\n')

        def appJar = component('application', options.missingNamingFact as String)
        def operatorJar = component('operator')
        def contractJar = component('contract')
        def contract = [artifact: 'inspection:endpoint:1', types: ['inspection.contract.Endpoint']]
        def preparation = options.trivial ? [mode: 'trivial'] :
            [mode: 'joint', type: 'inspection.application.OrdersPreparer', jar: APP_JAR, views: [
                [type: 'inspection.application.OrderView', jar: APP_JAR],
                [type: 'inspection.application.RecordsView', jar: APP_JAR, mount: 'current', sourceMember: 'records'],
                [type: 'inspection.application.RecordsView', jar: APP_JAR, mount: 'archive', sourceMember: 'records']]]
        def applicationDescriptor = [
            jars: [APP_JAR], roots: [application: [
                type: options.profiledLink ? 'inspection.application.ProfiledOrders' : 'inspection.application.Orders',
                jar: APP_JAR]],
            preparation: preparation, requiresContracts: [database: contract + [sha256: digest(contractJar)]],
            inputs: [catalog: [type: 'inspection.application.Catalog', jar: APP_JAR, required: true,
                schemas: ['inspection.application.Catalog.schema.json']],
                optionalCatalog: [type: 'inspection.application.Catalog', jar: APP_JAR, required: false,
                    schemas: ['inspection.application.Catalog.schema.json']]],
            renderer: [type: 'inspection.application.OrdersRenderer', jar: APP_JAR]
        ]
        if (options.profiledLink) applicationDescriptor.inputs.unaliasedCatalog = applicationDescriptor.inputs.optionalCatalog
        def contents = [(APP_JAR): appJar]
        if (options.scriptTarget) {
            applicationDescriptor.renderer = [script: [bundle: 'result.yaml']]
            applicationDescriptor.targets = [[jar: APP_JAR, types: [options.scriptTarget]]]
            applicationDescriptor.scripts = [directory: 'render', entries: ['main.render.groovy']]
            contents['render/main.render.groovy'] = 'intentionally not evaluated {'.bytes
        }
        archive(APP_ZIP, 'application', 'orders', applicationDescriptor, contents)
        archive(OPERATOR_ZIP, 'operations', 'platform', [
            jars: [OPERATOR_JAR, CONTRACT_JAR], roots: [environment: [type: 'inspection.operator.Stage', jar: OPERATOR_JAR]],
            providesContracts: [database: contract + [jar: CONTRACT_JAR]]
        ], [(OPERATOR_JAR): operatorJar, (CONTRACT_JAR): contractJar])
    }

    private void resolveTest() {
        def resolved = invoke('resolve', '--deployment', 'orders', '-s', 'test', '-st')
        assert resolved.status == 0 : resolved.err
    }

    private Map callableInspection() {
        var request = OpsInvocation.Create.FromStruct([
            action: 'inspect', checkout: checkout.toString(), deployment: 'orders', stage: 'test', format: 'json'
        ])
        var out = new StringWriter()
        ExitStatus status = GitOpsRenderer.operations(request, new PrintWriter(out))
        [status: status, out: out.toString()]
    }

    private def callableReport() {
        def target = new GitOpsTarget(checkout, null, null, 'orders', null, null, 'test')
        def selection = CheckoutRepository.select(target, CheckoutRepository.Command.INSPECT).selected()
        def admitted = selection.cached()
        def operator = admitted.operations().product()
        def scoped = selection.readScopedApplication()
        def files = GitOpsRenderer.modelFiles(selection, operator.descriptor(), scoped)
        OperationsInspection.inspect(admitted.application().product(), operator, files.operations(), files.assignments(),
            files.application(), selection.checkout(), selection.deployment().models.inputs, selection.stageName(), scoped)
    }

    private static Map selection(String id, String path) { [id: id, version: '1', location: path] }

    private def invoke(String... argv) {
        call(argv.toList() + ['--checkout', checkout.toString()])
    }

    private static def call(List<String> argv) {
        def out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream()
        int status = SchelmCli.run(argv as String[], new PrintStream(out), new PrintStream(err), [:])
        [status: status, out: out.toString('UTF-8'), err: err.toString('UTF-8')]
    }

    private def executable(String... argv) {
        def stdout = checkout.resolve('process.stdout').toFile()
        def stderr = checkout.resolve('process.stderr').toFile()
        def command = JourneyJava.command() + ['-jar', System.getProperty('schelm.cli.jar')] + argv.toList()
        def builder = new ProcessBuilder(command).directory(checkout.toFile()).redirectOutput(stdout).redirectError(stderr)
        builder.environment().remove('SCHELM_VERBOSITY')
        def process = builder.start()
        try {
            assert process.waitFor(45, TimeUnit.SECONDS) : 'CLI process timed out'
            [status: process.exitValue(), out: stdout.getText('UTF-8'), err: stderr.getText('UTF-8')]
        } finally {
            if (process.alive) process.destroyForcibly()
        }
    }

    private static Map jsonObject(Map result) {
        assert !result.out.empty : result.err
        new JsonSlurper().parseText(result.out) as Map
    }

    private void write(String name, String content) {
        Path path = checkout.resolve(name)
        Files.createDirectories(path.parent)
        Files.writeString(path, content)
    }

    private void archive(String name, String kind, String id, Map descriptor, Map<String, byte[]> contents) {
        Path path = checkout.resolve(name)
        Files.createDirectories(path.parent)
        new ZipOutputStream(Files.newOutputStream(path)).withCloseable { zip ->
            def identity = [format: '1', representation: 'compiled', runtime: '1', kind: kind, id: id, version: '1']
            entry(zip, 'package.yaml', ManifestYaml.dump(identity + descriptor).getBytes('UTF-8'))
            contents.each { member, bytes -> entry(zip, member, bytes) }
        }
    }

    private static byte[] component(String name, String missingNamingFact = null) {
        Path classes = Path.of(System.getProperty('schelm.inspection.fixtures'))
        def bytes = new ByteArrayOutputStream()
        new JarOutputStream(bytes).withCloseable { jar ->
            Files.walk(classes.resolve('inspection').resolve(name)).withCloseable { paths ->
                paths.filter(Files::isRegularFile).sorted().forEach { path ->
                    byte[] content = Files.readAllBytes(path)
                    if (path.fileName.toString() == "${missingNamingFact}.class") content = withoutNamingPresence(content)
                    entry(jar, classes.relativize(path).toString().replace(File.separatorChar, '/' as char), content)
                }
            }
            if (name == 'application')
                entry(jar, 'META-INF/schelm/json-schema/inspection.application.Catalog.schema.json',
                    '{"type":"object","properties":{"databaseKey":{"type":"string"}},"required":["databaseKey"]}'.bytes)
        }
        bytes.toByteArray()
    }

    private static byte[] withoutNamingPresence(byte[] content) {
        def reader = new ClassReader(content)
        def writer = new ClassWriter(reader, 0)
        boolean removed = false
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                def downstream = super.visitAnnotation(descriptor, visible)
                if (descriptor != 'Lcom/blackbuild/klum/ast/runtime/generated/GeneratedInput$Schema;') return downstream
                new AnnotationVisitor(Opcodes.ASM9, downstream) {
                    @Override void visit(String name, Object value) {
                        if (name == 'namingExplicit') {
                            assert value == false
                            removed = true
                        } else {
                            super.visit(name, value)
                        }
                    }
                }
            }
        }, 0)
        assert removed : 'The RC.2 fixture must emit an explicit naming member before it is removed'
        writer.toByteArray()
    }

    private String memberDigest(String archive, String name) {
        new ZipFile(checkout.resolve(archive).toFile()).withCloseable { zip ->
            zip.getInputStream(zip.getEntry(name)).withCloseable { digest(it.bytes) }
        }
    }

    private static void entry(ZipOutputStream zip, String path, byte[] bytes) {
        zip.putNextEntry(new ZipEntry(path))
        zip.write(bytes)
        zip.closeEntry()
    }

    private static String digest(byte[] bytes) {
        HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(bytes))
    }
}
