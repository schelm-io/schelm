// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import io.schelm.api.FactAssignments
import io.schelm.api.ModelFileLoader
import io.schelm.artifact.ArtifactChecks
import io.schelm.artifact.ArtifactSnapshot
import io.schelm.distribution.PackageResolver
import io.schelm.distribution.PreparedProduct
import io.schelm.renderer.PackageRenderContext
import org.yaml.snakeyaml.Yaml
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import java.util.function.BiConsumer
import java.util.logging.Handler
import java.util.logging.Logger
import java.util.logging.LogRecord
import java.util.jar.JarOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

import static io.schelm.distribution.PackageResolver.AdmissionAction.*
import static io.schelm.runtime.ModelRenderFailure.Stage.*
import static io.schelm.runtime.PreparationCompleteness.Assessment.*
import static io.schelm.runtime.PreparationCompleteness.ProblemKind.*
import static java.util.concurrent.TimeUnit.MILLISECONDS
import static java.util.concurrent.TimeUnit.SECONDS

class OperationsInspectionSpec extends Specification {
    private static final String APP_JAR = 'lib/application.jar'
    private static final String OPS_JAR = 'lib/operator.jar'
    private static final String CONTRACT_JAR = 'lib/endpoint-1.jar'
    private static final Map DATABASE_CONTRACT = [artifact: 'inspection:endpoint:1', types: ['inspection.contract.Endpoint']]
    private static final String MANAGED_TYPE = 'inspection.application.ManagedOrders'
    private static final String KEYED_TYPE = 'inspection.application.KeyedOrders'
    private static final List<String> SCHEMA_TYPES = [MANAGED_TYPE, KEYED_TYPE]
    private static final String STAGE = 'test'
    private static final String CATALOG = 'catalog.yaml'

    @TempDir Path checkout
    private final List<Observation> events = []
    private final Logger logger = Logger.getLogger('schelm.inspection.fixture')
    private final Handler listener = new Handler() {
        @Override void publish(LogRecord record) {
            events.add(new Observation(record.message, record.parameters[0], Thread.currentThread().contextClassLoader))
        }
        @Override void flush() {}
        @Override void close() {}
    }
    private record Observation(String phase, Object value, ClassLoader loader) {}
    private boolean previousLogging
    private byte[] applicationJar, operatorJar, contractJar
    private File application, environment, assignment

    def setup() {
        previousLogging = logger.useParentHandlers
        logger.useParentHandlers = false
        logger.addHandler(listener)
        applicationJar = jar('application')
        operatorJar = jar('operator')
        contractJar = jar('contract')
        archive('platform', descriptor('operations', 'platform') + [
            jars: [OPS_JAR, CONTRACT_JAR], roots: [environment: [type: 'inspection.operator.Stage', jar: OPS_JAR]],
            providesContracts: [database: DATABASE_CONTRACT + [jar: CONTRACT_JAR]]
        ], [(OPS_JAR): operatorJar, (CONTRACT_JAR): contractJar])
        application = source('application.yaml', 'version: "1"\nrecords: {label: current}\n')
        environment = source('environment.yaml', 'zone: local\nprimary: {host: primary.test}\n')
        source(CATALOG, 'databaseKey: inventory.alias')
    }

    def cleanup() {
        logger.removeHandler(listener)
        logger.useParentHandlers = previousLogging
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/runtime/README.md#inspect-selected-operations')
    @Issue('https://github.com/schelm-io/schelm/issues/138')
    def 'inspection and render complete the same declared LINK and use the exact original Package types'() {
        given:
        def admitted = admit()
        ClassLoader caller = Thread.currentThread().contextClassLoader

        when:
        def report = inspect(admitted)
        def observed = events.collectEntries { [(it.phase()): it] }
        def loader = observed.application.loader()
        def original = observed.inventory.value().facts.primary
        def rootRole = roles(report).database
        def archiveRole = roles(report)['archive.endpoint']
        def currentRole = roles(report)['current.endpoint']

        then:
        report.assessment() == SATISFIED
        report.application().archiveSha256() == digest(Files.readAllBytes(checkout.resolve('orders.zip')))
        report.application().descriptorSha256() == admitted.application().descriptorSha256()
        report.inventory().operations().archiveSha256() == digest(Files.readAllBytes(checkout.resolve('platform.zip')))
        report.inventory().operations().descriptorSha256() == admitted.operations().descriptorSha256()
        report.imperativeDemand().name() == 'UNASSESSED'
        report.jointPreparation().name() == 'UNASSESSED'
        report.rendering().name() == 'UNASSESSED'
        rootRole.evaluatedKey() == 'inventory.alias'
        rootRole.resolution().matchedKey() == 'inventory.alias'
        rootRole.resolution().handle() == 'primary'
        rootRole.resolution().factOrigin() == 'environment.yaml#/primary'
        rootRole.declaration().contract().member().sha256() == digest(contractJar)
        rootRole.declaration().id().declaration().jarSha256() == digest(applicationJar)
        report.inventory().facts().first().concreteType().member().sha256() == digest(operatorJar)
        currentRole.declaration().id().declaration() == archiveRole.declaration().id().declaration()
        currentRole.declaration().id().occurrence() != archiveRole.declaration().id().occurrence()
        events*.phase() == ['data', 'environment', 'inventory', 'application']
        events.every { it.loader().is(loader) }
        observed.application.value().catalog.is(observed.data.value())
        original.is(observed.environment.value().primary)
        original.getClass().classLoader.is(loader)
        loader.loadClass('inspection.contract.Endpoint').isInstance(original)
        loader.loadClass('inspection.contract.Endpoint').classLoader.is(loader)
        loader.findResource('inspection/operator/Stage.class') == null
        Thread.currentThread().contextClassLoader.is(caller)

        when:
        events.clear()
        render(admitted)

        then:
        events*.phase() == ['data', 'environment', 'strict inventory', 'application', 'view',
                            'records view', 'records view', 'preparer constructor', 'prepare',
                            'renderer constructor', 'render']
        events.find { it.phase() == 'application' }.value().databaseKey == rootRole.evaluatedKey()
        events.find { it.phase() == 'view' }.value().is(events.find { it.phase() == 'prepare' }.value())
        Thread.currentThread().contextClassLoader.is(caller)
    }

    def 'interrupted scoped callers wait for their Package action to finish'() {
        given:
        def admitted = admit()
        def input = new ScopedApplication.Yaml(Path.of('example.yaml'), 'test source', [:])
        def scoped = new ScopedApplication([input], input)
        def started = new CountDownLatch(1)
        def interrupted = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def returned = new CountDownLatch(1)
        def outcome = new AtomicReference<Throwable>()
        def caller = Thread.startVirtualThread {
            try {
                ModelInvocation.withPackages(admitted.application().product(), admitted.operations().product(), scoped) {
                    started.countDown()
                    try {
                        if (!release.await(10, SECONDS)) throw new IllegalStateException('Package action was not released')
                    } catch (InterruptedException ignored) {
                        interrupted.countDown()
                        if (!release.await(10, SECONDS)) throw new IllegalStateException('Package action was not released')
                    }
                }
            } catch (Throwable failure) {
                outcome.set(Thread.currentThread().isInterrupted() ? failure : new AssertionError('Interrupt flag cleared'))
            } finally {
                returned.countDown()
            }
        }

        expect:
        started.await(10, SECONDS)

        when:
        caller.interrupt()

        then:
        interrupted.await(10, SECONDS)
        !returned.await(250, MILLISECONDS)

        when:
        release.countDown()

        then:
        returned.await(10, SECONDS)
        outcome.get() instanceof InterruptedException

        cleanup:
        release?.countDown()
        caller?.join(10_000)
    }

    def 'checked evidence observes the original final output once while its compiled pair is open'() {
        given:
        def api = admit(joint(), false, 'catalog', 'inspection.application.Orders', 'records-api')
        Path operatorArchive = checkout.resolve('platform.zip')
        byte[] originalOperator = Files.readAllBytes(operatorArchive)
        String originalOperatorDigest = digest(originalOperator)
        // Make a rewrite observable even if both ZIPs fall in the same timestamp tick.
        Files.setLastModifiedTime(operatorArchive, FileTime.fromMillis(0))
        FileTime originalModified = Files.getLastModifiedTime(operatorArchive)
        def store = admit(joint(), false, 'catalog', 'inspection.application.Orders', 'records-store')
        source(CATALOG, 'databaseKey: inventory.alias\noutputCheck: accept')
        ClassLoader caller = Thread.currentThread().contextClassLoader
        def ordinary = render(api)
        def ordinaryEvents = events*.phase()
        def previousRoot = events.find { it.phase() == 'application' }.value().getClass()
        events.clear()

        when:
        def checked = render(store) { snapshot, requests ->
            def loader = Thread.currentThread().contextClassLoader
            assert events.last().phase() == 'required check'
            assert requests*.inputs() == ['accept']
            assert requests.first().checker().getClass().classLoader.is(loader)
            assert loader.findResource('inspection/application/OrdersRenderer.class') != null
            assert snapshot == ordinary
            events.add(new Observation('checked evidence', null, loader))
        }

        then:
        Files.getLastModifiedTime(operatorArchive) == originalModified
        Files.readAllBytes(operatorArchive) == originalOperator
        api.operations().product().archiveSha256() == originalOperatorDigest
        store.operations().product().archiveSha256() == originalOperatorDigest
        checked == ordinary
        events*.phase() == ordinaryEvents + 'checked evidence'
        events.count { it.phase() == 'required check' } == 1
        def root = events.find { it.phase() == 'application' }.value().getClass()
        root.name == previousRoot.name
        !root.is(previousRoot)
        Path.of(previousRoot.protectionDomain.codeSource.location.toURI()) == api.application().product().role('applicationJar')
        Path.of(root.protectionDomain.codeSource.location.toURI()) == store.application().product().role('applicationJar')
        root.protectionDomain.codeSource.location != previousRoot.protectionDomain.codeSource.location
        events.last().loader().is(root.classLoader)
        events.last().loader().findResource('inspection/application/OrdersRenderer.class') == null
        Thread.currentThread().contextClassLoader.is(caller)
    }

    def 'member check #policy retains its rendering failure and supplies no checked evidence'() {
        given:
        def admitted = admit()
        source(CATALOG, "databaseKey: inventory.alias\noutputCheck: ${policy}")
        ClassLoader caller = Thread.currentThread().contextClassLoader

        when:
        render(admitted) { snapshot, requests ->
            throw new AssertionError('Failed member must not provide checked evidence')
        }

        then:
        def failure = thrown(ModelRenderFailure)
        failure.stage() == RENDERING
        cause.isInstance(failure.cause)
        failure.cause.message.contains(message)
        events.count { it.phase() == 'required check' } == 1
        events.last().loader().findResource('inspection/application/OrdersRenderer.class') == null
        Thread.currentThread().contextClassLoader.is(caller)

        where:
        policy      | cause                       | message
        'reject'    | ArtifactChecks.CheckFailure | 'FIXTURE_CHECK'
        'exception' | IllegalStateException       | 'required check threw'
    }

    def 'decoded scoped root commands are stable and retain explicit null'() {
        given:
        def commands = [example: null]
        def input = new ScopedApplication.Yaml(Path.of('example.yaml'), 'test source', commands)

        when:
        commands.remove('example')
        commands.put('late', 'value')

        then:
        input.body() == [example: null]
    }

    def 'managed inspection completes the exact root with #recipe defaults'() {
        given:
        def admitted = admit(joint(), false, 'catalog', MANAGED_TYPE)
        source(CATALOG, 'databaseKey: inventory.alias\nobserveRootLinks: true')
        Map service = ['service-key': 'records-api', records: [label: 'current', version: '9.1'],
                       metadata: [version: 'opaque'], features: ['service']]
        List defaults = recipe == 'none' ? [] : [
            yaml('defaults.yaml', recipe == 'empty' ? [:] : ['observe-recipe': 'base', features: ['base']])
        ]
        def tokens = OperationsInspection.managedMember(admitted.application().product(), admitted.operations().product())
        assert events.empty

        when:
        def report = inspectManaged(admitted, service, defaults)
        def completed = events.find { it.phase() == 'application' }
        def phases = events*.phase()

        then:
        tokens.rootNames() == ['version'] as Set
        tokens.schemaResource() == MANAGED_TYPE + '.schema.json'
        tokens.schemaProperty() == 'version'
        tokens.serviceSchemaResource() == tokens.schemaResource()
        report.assessment() == SATISFIED
        phases.count('data') == 1
        phases.count('environment') == 1
        phases.count('inventory') == 1
        phases.count('application') == 1
        events.findAll { it.phase() == 'recipe' }*.value() == (recipe == 'real' ? ['base'] : [])
        events.findAll { it.phase() == 'root version' }*.value() == ['1']
        phases.indexOf('root version') < phases.indexOf('application')
        events.findAll { it.phase() == 'root links' }*.value() == [['inventory.alias', null]]
        completed.value().version == '1'
        completed.value().serviceName == 'records-api'
        completed.value().records.version == '9.1'
        completed.value().metadata.version == 'opaque'
        completed.value().features == (recipe == 'real' ? ['base', 'service'] : ['service'])
        completed.value().catalog.is(events.find { it.phase() == 'data' }.value())
        completed.value().getClass().is(completed.loader().loadClass(MANAGED_TYPE))
        completed.value().getClass().protectionDomain.codeSource.location.toURI() ==
            admitted.application().product().role('applicationJar').toUri()
        report.bindings().first().declaration().contract().member().sha256() == digest(contractJar)

        where:
        recipe << ['none', 'empty', 'real']
    }

    def 'managed version key presence in #input rejects #value before any recipe, input or Operations effects'() {
        given:
        def admitted = admit(joint(), false, 'catalog', MANAGED_TYPE)
        Map service = ['service-key': 'records-api', records: [label: 'current']]
        List defaults = [yaml('early.yaml', ['observe-recipe': 'must not run']),
                         yaml('late.yaml', input == 'last defaults' ? [version: value] : [:])]
        if (input == 'service') service.version = value

        when:
        inspectManaged(admitted, service, defaults)

        then:
        def failure = thrown(ModelRenderFailure)
        failure.stage() == APPLICATION_MODEL
        failure.validationDiagnostics().any { it.location() == path + '#/version' }
        events.empty

        where:
        input           | value  | path
        'service'       | '1'    | 'application.yaml'
        'service'       | '2'    | 'application.yaml'
        'service'       | null   | 'application.yaml'
        'last defaults' | '1'    | 'late.yaml'
        'last defaults' | '2'    | 'late.yaml'
        'last defaults' | null   | 'late.yaml'
    }

    def 'managed completion still validates other required properties and independent YAML still requires version'() {
        given:
        def admitted = admit(joint(), false, 'catalog', MANAGED_TYPE)

        when:
        inspectManaged(admitted, [records: [label: 'current']], [])

        then:
        def missingService = thrown(ModelRenderFailure)
        missingService.stage() == APPLICATION_MODEL
        missingService.validationDiagnostics().any { it.location().contains('#serviceName') }
        events.findAll { it.phase() == 'root version' }*.value() == ['1']

        when:
        application.text = 'service-key: records-api\nrecords: {label: current}\n'
        inspect(admitted)

        then:
        def missingVersion = thrown(ModelRenderFailure)
        missingVersion.stage() == APPLICATION_MODEL
        missingVersion.validationDiagnostics().any { it.location().contains('#version') }

        when:
        application = source('independent.groovy', '''
            version 'independent'
            serviceName 'records-api'
            records { label 'current' }
        ''')
        def independent = inspect(admitted)

        then:
        independent.assessment() == SATISFIED
        events.findAll { it.phase() == 'root version' }.last().value() == null
        events.findAll { it.phase() == 'application' }.last().value().version == 'independent'
    }

    def 'a changed root schema cannot claim the original managed property before callbacks'() {
        given:
        applicationJar = jar('application') { String file, byte[] original ->
            if (file != MANAGED_TYPE + '.schema.json') return original
            Map document = new JsonSlurper().parse(original) as Map
            document['$defs'][MANAGED_TYPE + '_DSL$Builder'].put('allOf', [[required: ['version']]])
            JsonOutput.toJson(document).getBytes('UTF-8')
        }
        def admitted = admit(joint(), false, 'catalog', MANAGED_TYPE)

        when:
        inspectManaged(admitted, ['service-key': 'records-api'], [])

        then:
        def failure = thrown(ModelRenderFailure)
        failure.stage() == PACKAGE_LOADING
        failure.cause.message.contains('Original generated schema does not expose the admitted managed property')
        events.empty
    }

    def 'a declared LINK collision rejects both the inert token and managed execution before callbacks'() {
        given:
        def admitted = admit(joint(), false, 'versionAlias', MANAGED_TYPE)

        when:
        OperationsInspection.managedMember(admitted.application().product(), admitted.operations().product())

        then:
        def tokenFailure = thrown(ModelRenderFailure)
        tokenFailure.stage() == PACKAGE_LOADING
        tokenFailure.cause.message.contains("Ambiguous reserved structured name 'version'")
        events.empty

        when:
        inspectManaged(admitted, ['service-key': 'records-api'], [])

        then:
        def completionFailure = thrown(ModelRenderFailure)
        completionFailure.stage() == PACKAGE_LOADING
        completionFailure.cause.message == tokenFailure.cause.message
        events.empty
    }

    def 'a keyed Application uses the filename identity and identifies the keyless schema for service input'() {
        given:
        def admitted = admit([mode: 'trivial'], false, 'catalog', KEYED_TYPE)
        def tokens = OperationsInspection.managedMember(admitted.application().product(), admitted.operations().product())
        assert events.empty

        when:
        def report = inspectManaged(admitted, [:], [])
        def keyed = events.findAll { it.phase() == 'keyed root' }*.value()

        then:
        report.assessment() == SATISFIED
        keyed == [['application', '1', 'inventory.alias']]
        events.find { it.phase() == 'keyed link' }.value().is(events.find { it.phase() == 'data' }.value())
        tokens.schemaResource() == KEYED_TYPE + '.schema.json'
        tokens.serviceSchemaResource() == KEYED_TYPE + '.builder-body.schema.json'
        tokens.schemaProperty() == 'version'
    }

    def 'pending publications and an unavailable source remain visible despite satisfied assignments'() {
        given:
        def admitted = admit()
        environment.append('pending: {host: pending.test}\n')
        application.text = 'version: "1"'
        assignment = source('assignments/test.yaml',
            'roles: {database: primary, current.endpoint: primary, archive.endpoint: primary, extra: primary}')

        when:
        def report = inspect(admitted)

        then:
        report.assessment() == PARTIAL
        report.sources()*.status()*.name() == ['PENDING', 'PENDING']
        report.bindings()*.status()*.name().unique() == ['SATISFIED']
        report.inventory().pending()*.handle() == ['pending']
        report.unverifiedAssignments()*.role() == ['extra']
        roles(report).database.assignment().origin() == 'assignments/test.yaml'
        roles(report).database.assignment().member() == '/roles/database'
        events*.phase() == ['data', 'environment', 'inventory', 'application']

        when: 'a known missing assignment is assessed alongside the pending evidence'
        assignment.text = 'roles: {database: absent, extra: primary}'
        def missing = inspect(admitted)

        then:
        missing.assessment() == INCOMPLETE
        roles(missing).database.status().name() == 'MISSING'
        missing.inventory().pending()*.handle() == ['pending']

        when: 'strict Operations validation evaluates the deferred publication'
        events.clear()
        OperationsModels.validate(admitted.operations().product(), operations(), checkout, STAGE)

        then:
        events*.phase().containsAll(['strict inventory', 'computed publication'])
    }

    def 'known conflicting inventory blocks a report even when an assignment can choose an original'() {
        given:
        def admitted = admit()
        environment.append('duplicate: {host: duplicate.test}\n')
        assignment = source('assignments/test.yaml', 'roles: {database: primary}')

        when:
        def report = inspect(admitted)

        then:
        report.assessment() == INCOMPLETE
        report.inventory().conflicts()*.key().toSet() == ['inventory.primary', 'inventory.alias'] as Set
        roles(report).database.status().name() == 'SATISFIED'
        roles(report)['archive.endpoint'].status().name() == 'CONFLICTING'
    }

    def 'different long mount names retain their role and occurrence identities'() {
        given:
        String prefix = 'records' + ('x' * 512)
        Set<String> mounts = [prefix + '1', prefix + '2'] as Set
        def preparation = joint()
        preparation.views = mounts.collect { [type: 'inspection.application.RecordsView', jar: APP_JAR, mount: it, sourceMember: 'records'] }
        def admitted = admit(preparation)
        String role = prefix + '1.endpoint'
        assignment = source('assignments/test.yaml', "roles: {${role}: primary, extra: primary}")

        when:
        def report = inspect(admitted)

        then:
        report.assessment() == PARTIAL
        report.inventory().status().name() == 'COMPLETE'
        report.sources()*.status()*.name().unique() == ['SATISFIED']
        report.bindings()*.status()*.name().unique() == ['SATISFIED']
        report.bindings()*.declaration()*.id()*.occurrence()*.mount().toSet() == mounts
        report.bindings()*.declaration()*.id()*.declaration().unique().size() == 1
        roles(report)[role].assignment().member() == "/roles/${role}"
        roles(report)[role].resolution().assignment() == roles(report)[role].assignment()
        report.unverifiedAssignments()*.role() == ['extra']
    }

    def 'long Fact handles join assignments, resolutions and pending evidence to the exact original'() {
        given:
        def admitted = admit()
        String prefix = 'pg-' + ('x' * 512)
        String available = prefix + '-available '
        String pending = prefix + '-pending\t\u200b'
        def yaml = new Yaml()
        environment.text = yaml.dump([zone: 'local', endpoints: [
            availableHandle: available, available: [host: 'available.test'],
            pendingHandle: pending, undecided: [host: 'pending.test']
        ]])
        assignment = source('assignments/test.yaml', yaml.dump([roles: [database: available, extra: pending]]))

        when:
        def report = inspect(admitted)
        def selection = roles(report).database
        def waiting = report.inventory().pending().first()
        def originals = report.inventory().facts().collectEntries { [(it.handle()): it] }

        then:
        report.assessment() == PARTIAL
        originals.keySet() == [available, pending] as Set
        selection.status().name() == 'SATISFIED'
        selection.assignment().handle() == available
        selection.resolution().assignment().handle() == available
        selection.resolution().handle() == available
        originals[selection.resolution().handle()].aliases()*.key().toSet() == ['inventory.primary', 'inventory.alias'] as Set
        waiting.handle() == pending
        originals[waiting.handle()].concreteType().name() == 'inspection.operator.PendingEndpoint'
        report.unverifiedAssignments().first().assignment().handle() == pending
        !events*.phase().contains('computed publication')
    }

    def 'an authored description warning leaves a completed zero-declaration scope satisfied'() {
        given:
        def admitted = admit([mode: 'trivial'], true)
        environment.text = 'zone: local\nprimary: {host: primary.test, failDescription: true}'

        when:
        def report = inspect(admitted)

        then:
        report.assessment() == SATISFIED
        report.application().id() == 'orders'
        report.application().archiveSha256() == admitted.application().product().archiveSha256()
        report.inventory().operations().id() == 'platform'
        report.sources().empty && report.bindings().empty
        report.problems()*.kind() == [DESCRIPTION_UNAVAILABLE]
        events*.phase() == ['data', 'environment', 'inventory', 'application']

        when:
        assignment = source('assignments/test.yaml', 'roles: {database: primary}')
        def blocked = inspect(admitted)

        then:
        blocked.assessment() == INCOMPLETE
        blocked.problems()*.kind().toSet() == [DESCRIPTION_UNAVAILABLE, TRIVIAL_ASSIGNMENTS] as Set
        blocked.unverifiedAssignments()*.role() == ['database']
    }

    def 'callable evidence distinguishes unavailable required inputs from invalid ones'() {
        given:
        def admitted = admit([mode: 'trivial'])
        def app = admitted.application().product()
        def ops = admitted.operations().product()
        def urls = (app.jars() + ops.jars()).collect { it.toURI().toURL() } as URL[]
        def loader = new URLClassLoader(urls, getClass().classLoader)
        def other = new URLClassLoader(urls, getClass().classLoader)
        Path foreignJar = Files.write(checkout.resolve('unadmitted.jar'), jar('foreign'))
        def descendant = new URLClassLoader([foreignJar.toUri().toURL()] as URL[], loader)
        def plan = PreparationCompleteness.admit(app, ops, loader)
        def inventory = OperationsModels.inspectInventory(ops, operations(), checkout, STAGE, loader)
        def completed = loadOrders(app, loader)
        def foreign = loadOrders(app, other)
        def foreignType = descendant.loadClass('inspection.foreign.ForeignOrders')
        def context = DeclaredInputs.admit(app, foreignType.superclass, loader).construct(checkout, [catalog: CATALOG]).context()
        def foreignSubclass = ModelFileLoader.load(foreignType, application, context, null, descendant)
        def foreignInventory = OperationsModels.inspectInventory(ops, operations(), checkout, STAGE, other)
        def wrongAssignments = ModelFileLoader.loadYaml(FactAssignments, 'roles: {database: primary}', 'wrong.yaml', 'other')

        expect:
        plan.declarations(STAGE).assessment() == PARTIAL
        plan.declarations(STAGE).application().id() == 'orders'
        plan.inspect(STAGE, null, inventory, null).applicationInput().name() == 'UNAVAILABLE'
        plan.inspect(STAGE, null, inventory, null).assessment() == PARTIAL
        plan.inspect(STAGE, completed, null, null).assessment() == PARTIAL
        PreparationCompleteness.inventoryOnly(STAGE, ops, inventory).assessment() == PARTIAL
        PreparationCompleteness.inventoryOnly(STAGE, ops, inventory).application() == null
        plan.inspect(STAGE, foreign, inventory, null).applicationInput().name() == 'INVALID'
        plan.inspect(STAGE, foreign, inventory, null).assessment() == INCOMPLETE
        completed.getClass().isInstance(foreignSubclass)
        plan.inspect(STAGE, foreignSubclass, inventory, null).assessment() == INCOMPLETE
        plan.inspect(STAGE, foreignSubclass, inventory, null).problems()*.kind() == [INVALID_APPLICATION]
        plan.inspect(STAGE, completed, foreignInventory, null).problems()*.kind() == [INVALID_INVENTORY]
        plan.inspect(STAGE, completed, foreignInventory, null).assessment() == INCOMPLETE
        plan.inspect(STAGE, completed, inventory, wrongAssignments).problems()*.kind() == [INVALID_ASSIGNMENTS]
        plan.inspect(STAGE, completed, inventory, wrongAssignments).assessment() == INCOMPLETE

        cleanup:
        descendant?.close()
        other?.close()
        loader?.close()
    }

    def 'host failure retains the owned #stage phase and restores the caller context'() {
        given:
        def admitted = admit(joint(), false, failureSite == 'data contract' ? 'unknownLink' : 'catalog')
        Map<String, String> selections = [catalog: CATALOG]
        ClassLoader caller = Thread.currentThread().contextClassLoader
        switch (failureSite) {
            case 'input access': selections.catalog = 'absent.yaml'; break
            case 'input Model': source(CATALOG, '{}'); break
            case 'environment': environment.text = '{}'; break
            case 'inventory': environment.append('authored: {host: broken, address: "bad key"}\n'); break
            case 'assignments': assignment = source('assignments/test.yaml', 'roles: [invalid]'); break
            case 'application': application.text = '{}'; break
        }

        when:
        inspect(admitted, selections)

        then:
        def failure = thrown(ModelRenderFailure)
        failure.stage() == stage
        if (diagnostic) assert failure.validationDiagnostics().any { it.location().contains(diagnostic) }
        if (failureSite == 'input access') assert failure.cause.kind() == DeclaredInputFailure.Kind.SOURCE_ACCESS
        if (!events.empty) assert events.first().loader().findResource('inspection/operator/Stage.class') == null
        Thread.currentThread().contextClassLoader.is(caller)

        where:
        failureSite    | stage             | diagnostic
        'data contract' | PACKAGE_LOADING   | null
        'input access' | DATA_INPUTS       | null
        'input Model'  | DATA_INPUTS       | '#databaseKey'
        'environment'  | ENVIRONMENT_MODEL | '#zone'
        'inventory'    | FACT_INVENTORY    | null
        'assignments'  | FACT_ASSIGNMENTS  | null
        'application'  | APPLICATION_MODEL | '#version'
    }

    private Object loadOrders(PreparedProduct product, ClassLoader loader) {
        def type = product.metadata().rootType('application', io.schelm.api.Application, loader)
        def context = DeclaredInputs.admit(product, type, loader).construct(checkout, [catalog: CATALOG]).context()
        ModelFileLoader.load(type, application, context, null, loader)
    }

    private PreparationCompleteness.Report inspect(PackageResolver.Admission admitted, Map<String, String> selections = [catalog: CATALOG]) {
        OperationsInspection.inspect(admitted.application().product(), admitted.operations().product(), operations(),
            assignment, application, checkout, selections, STAGE)
    }

    private PreparationCompleteness.Report inspectManaged(PackageResolver.Admission admitted, Map service,
                                                           List<ScopedApplication.Yaml> defaults) {
        def scoped = new ScopedApplication(defaults, yaml('application.yaml', service),
                admitted.application().product().descriptor().version())
        OperationsInspection.inspect(admitted.application().product(), admitted.operations().product(), operations(),
            assignment, application, checkout, [catalog: CATALOG], STAGE, scoped)
    }

    private static ScopedApplication.Yaml yaml(String path, Map body) {
        new ScopedApplication.Yaml(Path.of(path), 'selected fixture', body)
    }

    private ArtifactSnapshot render(PackageResolver.Admission admitted,
                                    BiConsumer<ArtifactSnapshot, List<ArtifactChecks.Request<?>>> afterChecks = null) {
        def app = admitted.application().product()
        def context = new PackageRenderContext(app.role('rendererJar'), app.targetOwners(), app.scriptDirectory(),
            app.scriptEntries(), app.scriptHelpers(), app.source(), null, null, null, null)
        RenderRuntime.render(app, admitted.operations().product(), operations(), assignment, application, checkout,
            [catalog: CATALOG], STAGE, context, [], [], null, afterChecks)
    }

    private OperationsSources operations() { new OperationsSources(environment, null, [], []) }

    private static Map roles(PreparationCompleteness.Report report) {
        report.bindings().collectEntries { [(it.declaration().role()): it] }
    }

    private PackageResolver.Admission admit(Map preparation = joint(), boolean script = false, String dataLink = 'catalog',
                                            String root = 'inspection.application.Orders', String appId = 'orders') {
        def applicationDescriptor = descriptor('application', appId) + [
            jars: [APP_JAR], roots: [application: [type: root, jar: APP_JAR]],
            preparation: preparation, requiresContracts: [database: DATABASE_CONTRACT + [sha256: digest(contractJar)]],
            inputs: [(dataLink): [type: 'inspection.application.Catalog', jar: APP_JAR, required: true,
                schemas: ['inspection.application.Catalog.schema.json']]],
            renderer: script ? [script: [bundle: 'result.yaml']] :
                [type: 'inspection.application.OrdersRenderer', jar: APP_JAR]
        ]
        if (root in SCHEMA_TYPES)
            applicationDescriptor.roots.application.schemas = [root + '.schema.json', root + '.builder-body.schema.json']
        Map<String, byte[]> contents = [(APP_JAR): applicationJar]
        if (script) {
            applicationDescriptor.targets = [[jar: APP_JAR, types: ['inspection.application.Records']]]
            applicationDescriptor.scripts = [directory: 'render', entries: ['main.render.groovy']]
            contents['render/main.render.groovy'] = 'intentionally invalid Groovy {'.bytes
        }
        archive(appId, applicationDescriptor, contents)
        def appPin = pin(appId, null)
        def opsPin = pin('platform', 'default')
        PackageResolver.admit(checkout, STAGE, PackageResolver.LockPolicy.OPTIONAL, appPin, opsPin, RESOLVE, null, null)
        PackageResolver.admit(checkout, STAGE, PackageResolver.LockPolicy.OPTIONAL, appPin, opsPin, REPLAY, null, null)
    }

    private PackageResolver.PackagePin pin(String id, String profile) {
        new PackageResolver.PackagePin(new PackageResolver.Selection(id, '1', "${id}.zip"),
            null, checkout.resolve("locks/${id}.lock"), id, profile)
    }

    private static Map descriptor(String kind, String id) {
        [format: '1', representation: 'compiled', runtime: '1', kind: kind, id: id, version: '1']
    }

    private static Map joint() {
        [mode: 'joint', type: 'inspection.application.OrdersPreparer', jar: APP_JAR, views: [
            [type: 'inspection.application.OrderView', jar: APP_JAR],
            [type: 'inspection.application.RecordsView', jar: APP_JAR, mount: 'archive', sourceMember: 'records'],
            [type: 'inspection.application.RecordsView', jar: APP_JAR, mount: 'current', sourceMember: 'records']
        ]]
    }

    private void archive(String id, Map descriptor, Map<String, byte[]> contents) {
        new ZipOutputStream(Files.newOutputStream(checkout.resolve("${id}.zip"))).withCloseable { zip ->
            entry(zip, 'package.yaml', new Yaml().dump(descriptor).getBytes('UTF-8'))
            contents.each { path, bytes -> entry(zip, path, bytes) }
        }
    }

    private static byte[] jar(String component, Closure<byte[]> schema = { name, bytes -> bytes }) {
        Path classes = Path.of(System.getProperty('schelm.inspection.fixtures'))
        def bytes = new ByteArrayOutputStream()
        new JarOutputStream(bytes).withCloseable { jar ->
            Files.walk(classes.resolve('inspection').resolve(component)).withCloseable { paths ->
                paths.filter(Files::isRegularFile).sorted().forEach { path ->
                    entry(jar, classes.relativize(path).toString(), Files.readAllBytes(path))
                }
            }
            if (component == 'application') {
                entry(jar, 'META-INF/schelm/json-schema/inspection.application.Catalog.schema.json',
                    '{"type":"object","properties":{"databaseKey":{"type":"string"}},"required":["databaseKey"]}'.bytes)
                for (String type : SCHEMA_TYPES) {
                    for (String suffix : ['.schema.json', '.builder-body.schema.json']) {
                        String name = type + suffix
                        Path original = Path.of(System.getProperty('schelm.inspection.schemas'), name)
                        entry(jar, 'META-INF/schelm/json-schema/' + name, schema.call(name, Files.readAllBytes(original)))
                    }
                }
            }
        }
        bytes.toByteArray()
    }

    private static void entry(ZipOutputStream zip, String path, byte[] bytes) {
        zip.putNextEntry(new ZipEntry(path))
        zip.write(bytes)
        zip.closeEntry()
    }

    private File source(String path, String content) {
        Path file = checkout.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, content).toFile()
    }

    private static String digest(byte[] bytes) {
        HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(bytes))
    }
}
