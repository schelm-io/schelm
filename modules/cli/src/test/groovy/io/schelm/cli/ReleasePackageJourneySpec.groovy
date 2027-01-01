// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import com.sun.net.httpserver.HttpServer
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.json.JsonSlurperClassic
import groovy.yaml.YamlSlurper
import io.schelm.distribution.PackageResolver.Proof
import io.schelm.targets.yaml.ManifestYaml
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.FileSystems
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.jar.JarFile
import java.util.zip.ZipFile

import static java.nio.file.StandardOpenOption.APPEND
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Reuse the independently published original Application and Operator JARs in a cold checkout. */
class ReleasePackageJourneySpec extends Specification {
    private static final String VERSION = '0.1.0-SNAPSHOT'
    private static final String RELEASE = 'releases/records.yaml'
    private static final String PROJECT = 'ops/project.yaml'
    private static final String CATALOG = 'schelm-repo.yaml'
    private static final Map IDS = [api: 'api-service', sync: 'sync-service', orders: 'order-service']
    private static final Map MODULES = [api: 'api-service', sync: 'sync-service', orders: 'order', operator: 'ops']

    @TempDir Path root
    Map catalog
    Map selection
    Map project
    Path fixtures
    HttpServer server
    List<String> transfers = Collections.synchronizedList([])

    def setup() {
        root = root.toRealPath()
        fixtures = Path.of(System.getProperty('schelm.cli.fixtures'))
        catalog = [stages: [test: [production: false], prod: [production: true]],
                   defaultDeployment: 'api', deployments: [:], operationsProjects: [platform: [project: PROJECT, profile: 'default']],
                   releases: [records: [selection: RELEASE, members: IDS.keySet().toList()]]]
        selection = [version: VERSION, members: [:]]
        IDS.each { name, id ->
            addMember(name)
            selection.members[name] = [id: id, location: packagePath(name)]
            String fixture = name == 'orders' ? 'order' : MODULES[name]
            copy(fixtures.resolve(fixture).resolve(packagePath(name)), packagePath(name))
            // Deliberately invalid YAML verifies the package-only boundary, including the default deployment.
            file(model(name), 'model: [not finished')
        }
        addMember('preview', [applicationPackage: [id: IDS.api, version: VERSION, location: packagePath('api')]])
        project = [operatorProfiles: [default: [package: [id: 'reference-ops', version: VERSION, location: packagePath('operator')]]],
                   stages: [test: [environment: 'ops/test.yaml'], prod: [environment: 'ops/prod.yaml']]]
        file(PROJECT, project)
        copy(fixtures.resolve('order').resolve(packagePath('operator')), packagePath('operator'))
        ['test', 'prod'].each { copy(fixtures.resolve('order/models/prod.yaml'), "ops/${it}.yaml") }
        writeSelection()
    }

    def cleanup() { server?.stop(0) }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#resolving-and-pinning-a-release')
    @Issue('https://github.com/schelm-io/schelm/issues/148')
    def 'Records resolves three original pairs and writes a single reviewed Application release pin'() {
        when:
        def test = executable('resolve', '--release', 'records', '-e', 'test')
        def local = replay('test')

        then:
        test.code == 0
        test.out.empty
        test.err.contains("Verified release records:${VERSION} with 3 members")
        local.members().keySet() == IDS.keySet()
        local.members().values().every { member ->
            member.operatorContext() == 'platform' && member.operatorProfile() == 'default' &&
                member.pair().application().proof() == Proof.VERIFIED_LOCAL_SELECTION &&
                member.pair().operator().proof() == Proof.VERIFIED_LOCAL_SELECTION
        }
        IDS.every { name, id -> sameOriginal(local.members()[name].pair().application(), name, id) }
        sameOriginal(local.members().api.pair().operator(), 'operator', 'reference-ops')
        !Files.exists(root.resolve('locks'))

        when:
        def denied = cli('resolve', '--release', 'records', '-e', 'prod', '--write-lock')
        def context = executable('resolve', '--operations', 'platform', '-e', 'prod', '--write-lock')
        byte[] reviewedOperator = Files.readAllBytes(operatorLock('prod'))
        def write = executable('resolve', '--release', 'records', '-e', 'prod', '--write-lock')
        def reviewed = replay('prod')

        then:
        denied.code == 6
        denied.err.contains('Missing required Operator lock')
        context.code == 0
        write.code == 0
        write.out.empty
        write.err.contains('locks/prod/releases/records.lock')
        write.err.contains('locks/prod/operations/platform.lock')
        properties(groupLock('prod')).keySet().findAll { it.startsWith('members.') }.toSet() ==
            IDS.keySet().collectMany { ["members.${it}.id".toString(), "members.${it}.sha256".toString()] }.toSet()
        reviewed.members().keySet() == IDS.keySet()
        IDS.every { name, id ->
            def pair = reviewed.members()[name].pair()
            sameOriginal(pair.application(), name, id) &&
                pair.application().lock() == Path.of('locks/prod/releases/records.lock') &&
                pair.operator().lock() == Path.of('locks/prod/operations/platform.lock')
        }
        !Files.exists(root.resolve('locks/prod/deployments'))
        Files.readAllBytes(operatorLock('prod')) == reviewedOperator
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#inspecting-one-release-member')
    @Issue('https://github.com/schelm-io/schelm/issues/148')
    def 'Records inspects the selected member with the release-owned version and rejects even the same authored value'() {
        given: 'the original finished pairs and reviewed proofs for every member'
        file('ops/test.yaml', Files.readString(fixtures.resolve('api-service/models/environment.yaml')))
        file(model('api'), [config: [MESSAGE: 'records-api']])
        assert executable('resolve', '--operations', 'platform', '-e', 'test', '--write-lock').code == 0
        assert executable('resolve', '--release', 'records', '-e', 'test', '--write-lock').code == 0
        byte[] reviewed = Files.readAllBytes(groupLock())
        byte[] reviewedOperator = Files.readAllBytes(operatorLock())
        def proof = replay('test').members().api.pair()
        Path schemas = file('schemas/test/deployments/api/retained', 'previous schemas')
        Path output = file('published/records/test/retained', 'previous output')

        when: 'the selected API omits version and its siblings still have invalid, unopened YAML'
        def result = executable('ops', 'inspect', '--deployment', 'api', '-e', 'test', '--format', 'json')
        def text = cli('ops', 'inspect', '--deployment', 'api', '-e', 'test')
        def report = new JsonSlurper().parseText(result.out)

        then:
        result.code == 0
        report.scope.deploymentId == 'api'
        report.scope.operationsContext == 'platform'
        report.scope.operatorProfile == 'default'
        report.scope.release == [id: 'records', selectedMember: 'api', selection: RELEASE, versionPointer: '/version',
            version: VERSION, managedMember: 'io.schelm.api.Application#version', admittedMembers: ['api', 'orders', 'sync']]
        report.scope.application.modelFile == model('api')
        report.scope.application.archiveSha256 == proof.application().product().archiveSha256()
        report.scope.application.proof == [source: 'verified-lock', lockPath: 'locks/test/releases/records.lock']
        report.scope.operator.archiveSha256 == proof.operator().product().archiveSha256()
        report.scope.operator.proof == [source: 'verified-lock', lockPath: 'locks/test/operations/platform.lock']
        report.intrinsicOperations.models == 'completed'
        report.declaredSelection.status == 'satisfied'
        text.code == 0
        text.out.contains("Application.version = ${VERSION} ← ${RELEASE}#/version")

        when: 'the selected service redundantly supplies the same value'
        file(model('api'), [version: VERSION, config: [MESSAGE: 'records-api']])
        def rejected = cli('ops', 'inspect', '--deployment', 'api', '-e', 'test', '--format', 'json')

        then:
        rejected.code == 5
        rejected.out.empty
        rejected.err.contains(model('api') + '#/version')
        Files.readAllBytes(groupLock()) == reviewed
        Files.readAllBytes(operatorLock()) == reviewedOperator
        Files.readString(schemas) == 'previous schemas'
        Files.readString(output) == 'previous output'
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#authoring-one-release-member')
    @Issue('https://github.com/schelm-io/schelm/issues/148')
    def 'Records exports a release-owned authoring schema for API and the original schema for Preview'() {
        given:
        file(model('api'), [config: [MESSAGE: 'records-api']])
        file(model('preview'), [version: VERSION, config: [MESSAGE: 'records-preview']])
        catalog.deployments.api.scope = 'records-inputs'
        catalog.scopes = ['records-inputs': [defaults: 'defaults/api.yaml']]
        file('defaults/api.yaml', [:])
        writeSelection()
        assert executable('resolve', '--release', 'records', '-e', 'test').code == 0
        assert executable('resolve', '--deployment', 'preview', '-e', 'test').code == 0
        def proof = replay('test').members().api.pair().application()

        when:
        def api = executable('schemas', '--deployment', 'api', '-e', 'test')
        def preview = executable('schemas', '--deployment', 'preview', '-e', 'test')
        def application = proof.product().descriptor().schema().roots.application
        String originalName = application.type + '.schema.json'
        String viewName = application.type + '.authored-input.schema.json'
        Path apiSchemas = root.resolve('schemas/test/deployments/api')
        Path previewSchemas = root.resolve('schemas/test/deployments/preview')
        Map apiFiles = new YamlSlurper().parse(apiSchemas.resolve('associations.yaml').toFile()).files
        Map previewFiles = new YamlSlurper().parse(previewSchemas.resolve('associations.yaml').toFile()).files
        def json = new JsonSlurperClassic()
        Map view = json.parse(apiSchemas.resolve(viewName).toFile())
        Map original = json.parse(previewSchemas.resolve(originalName).toFile())
        Map viewRoot = view['$defs'][view['$ref'].split('/').last()]
        Map originalRoot = original['$defs'][URI.create(original['$ref']).fragment.split('/').last()]
        Map otherProperties = originalRoot['properties'].findAll { it.key != 'version' }
        List required = originalRoot['required']

        then:
        api.code == 0 && preview.code == 0
        api.err.contains('Defaults sources need Template-specific schemas and have no schema association')
        apiFiles[model('api')] == viewName
        !apiFiles.containsKey('defaults/api.yaml')
        !apiFiles.containsKey(model('sync'))
        previewFiles[model('preview')] == originalName
        !Files.exists(previewSchemas.resolve(viewName))
        view['description'].contains("records@${VERSION} at ${RELEASE}#/version")
        viewRoot['additionalProperties'] == false
        viewRoot['properties'] == otherProperties
        viewRoot['required'] == required - 'version'
        view['$defs'].subMap(original['$defs'].keySet()) == original['$defs']
        required.contains('version')
        application.schemas.every { name ->
            byte[] packaged = proof.product().directory().resolve(application.jar).toFile().with {
                new JarFile(it).withCloseable { jar -> jar.getInputStream(jar.getJarEntry("META-INF/schelm/json-schema/${name}")).bytes }
            }
            Files.readAllBytes(apiSchemas.resolve(name)) == packaged &&
                Files.readAllBytes(previewSchemas.resolve(name)) == packaged
        }
    }

    def 'a #alias alias to a #neighbor source preserves the selected managed export'() {
        given:
        assert cli('resolve', '--release', 'records', '-e', 'test', '--write-lock').code == 0
        assert cli('schemas', '--deployment', 'api', '-e', 'test').code == 0
        Path exported = root.resolve('schemas/test/deployments/api/associations.yaml')
        byte[] previous = Files.readAllBytes(exported)
        byte[] reviewed = Files.readAllBytes(groupLock())
        Path output = file('published/records/test/retained', 'previous output')
        Path selected = root.resolve(model('api'))
        String other = model(neighbor)
        if (alias == 'lexical') {
            Path descriptor = root.resolve(descriptor(neighbor))
            Files.writeString(descriptor, Files.readString(descriptor).replace(other, 'workloads/api/./application.yaml'))
            other = 'workloads/api/./application.yaml'
        } else {
            Path path = root.resolve(other)
            Files.deleteIfExists(path)
            if (alias == 'symlink') Files.createSymbolicLink(path, path.parent.relativize(selected))
            else Files.createLink(path, selected)
        }

        when:
        def failed = cli('schemas', '--deployment', 'api', '-e', 'test')

        then:
        failed.code == 3
        failed.out.empty
        failed.err.contains('Conflicting authoring schemas')
        failed.err.contains("${neighbor} (${role})")
        failed.err.contains('api (managed Application in release records)')
        failed.err.contains(model('api')) && failed.err.contains(other)
        Files.readAllBytes(exported) == previous
        Files.readAllBytes(groupLock()) == reviewed
        Files.readString(output) == 'previous output'

        where:
        alias      | neighbor  | role
        'lexical'  | 'preview' | 'independent Application'
        'symlink'  | 'sync'    | 'managed Application in release records'
        'hardlink' | 'preview' | 'independent Application'
        'hardlink' | 'sync'    | 'managed Application in release records'
    }

    def 'an unsupported generated root shape diagnoses the exact schema and preserves the export and reviewed pin'() {
        given:
        Path archive = root.resolve(packagePath('api'))
        Path definingJar = root.resolve('modified-app.jar')
        String schemaName
        FileSystems.newFileSystem(archive).withCloseable { contents ->
            Map descriptor = new YamlSlurper().parseText(Files.readString(contents.getPath('package.yaml')))
            def application = descriptor.roots.application
            schemaName = application.type + '.schema.json'
            Files.copy(contents.getPath(application.jar), definingJar)
            FileSystems.newFileSystem(definingJar).withCloseable { jar ->
                Path schema = jar.getPath('META-INF/schelm/json-schema', schemaName)
                Map document = new JsonSlurper().parseText(Files.readString(schema))
                document.allOf = [[required: ['version']]]
                Files.writeString(schema, JsonOutput.toJson(document))
            }
            Files.copy(definingJar, contents.getPath(application.jar), REPLACE_EXISTING)
        }
        assert cli('resolve', '--release', 'records', '-e', 'test', '--write-lock').code == 0
        byte[] reviewed = Files.readAllBytes(groupLock())
        Path previous = file('schemas/test/deployments/api/associations.yaml', 'previous associations')

        when:
        def result = cli('schemas', '--deployment', 'api', '-e', 'test')

        then:
        result.code == 6
        result.out.empty
        result.err.contains('[AUTHORING_SCHEMA]')
        result.err.contains('supported closed Application root shape')
        result.err.contains(IDS.api) && result.err.contains(schemaName)
        Files.readString(previous) == 'previous associations'
        Files.readAllBytes(groupLock()) == reviewed
    }

    def 'optional replay enforces a pin and a group write may rename, add and remove members without repinning an identity'() {
        given:
        assert cli('resolve', '--release', 'records', '-e', 'test', '--write-lock').code == 0
        byte[] old = Files.readAllBytes(groupLock())
        Path moved = copy(root.resolve(packagePath('api')), 'packages/moved.zip')
        selection.members.api.location = moved.toUri().toString()
        writeSelection()

        expect:
        cli('resolve', '--release', 'records', '-e', 'test', '--write-lock').code == 0
        Files.readAllBytes(groupLock()) == old

        when:
        selection.repository = fixtures.parent.resolve('fixture-repository').toUri().toString()
        selection.members.api = [id: IDS.api, module: 'io.schelm:api-service-package']
        writeSelection()

        then:
        cli('resolve', '--release', 'records', '-e', 'test', '--write-lock').code == 0
        Files.readAllBytes(groupLock()) == old

        when:
        addMember('web')
        catalog.deployments.remove('api')
        catalog.deployments.remove('orders')
        catalog.defaultDeployment = 'web'
        catalog.releases.records.members = ['web', 'sync', 'batch']
        addMember('batch')
        selection.members = [web: [id: IDS.api, location: 'packages/moved.zip'],
                             sync: selection.members.sync, batch: selection.members.orders]
        writeSelection()
        Files.writeString(moved, 'different archive bytes', APPEND)
        def stale = cli('resolve', '--release', 'records', '-e', 'test')
        def changed = cli('resolve', '--release', 'records', '-e', 'test', '--write-lock')

        then:
        stale.code == 6
        stale.err.contains('has members')
        changed.code == 6
        changed.err.contains('Checksum mismatch')
        Files.readAllBytes(groupLock()) == old

        when:
        Files.delete(moved)
        copy(root.resolve(packagePath('api')), 'packages/moved.zip')
        def replaced = cli('resolve', '--release', 'records', '-e', 'test', '--write-lock')
        def pins = properties(groupLock())

        then:
        replaced.code == 0
        pins['members.web.id'] == IDS.api
        pins['members.web.sha256'] == sha(Files.readAllBytes(moved))
        pins['members.batch.id'] == IDS.orders
        !pins.containsKey('members.api.id')
        !Files.exists(operatorLock())
        replay('test').members().web.pair().operator().proof() == Proof.VERIFIED_LOCAL_SELECTION
    }

    def 'group writes reject corrupt old evidence before transfers (#change)'() {
        given:
        assert cli('resolve', '--release', 'records', '-e', 'test', '--write-lock').code == 0
        def old = properties(groupLock())
        if (value == null) old.remove(change)
        else old[change] = value
        Files.newOutputStream(groupLock()).withCloseable { old.store(it, 'old reviewed file') }
        byte[] reviewed = Files.readAllBytes(groupLock())
        urlFor('api') { exchange -> serve(exchange, root.resolve(packagePath('api'))) }
        writeSelection()

        when:
        def result = cli('resolve', '--release', 'records', '-e', 'test', '--write-lock')

        then:
        result.code == 6
        result.err.contains("release lock locks/test/releases/records.lock")
        !result.err.contains('Verified')
        Files.readAllBytes(groupLock()) == reviewed
        transfers.empty

        where:
        change                   | value
        'stage'                  | 'prod'
        'scope'                  | 'application'
        'runtime'                | '1'
        'release.version'        | '  '
        'members.orders.id'      | null
        'members.orders.sha256'  | 'ffffffff'
    }

    def 'a malformed pin in a second Operator context fails the whole preflight before an Application transfer'() {
        given:
        catalog.operationsProjects.secondary = [project: PROJECT, profile: 'default']
        catalog.deployments.orders.operationsContext = 'secondary'
        file('locks/test/operations/secondary.lock', 'scope=application')
        urlFor('api') { exchange -> serve(exchange, root.resolve(packagePath('api'))) }
        writeSelection()

        when:
        def result = cli('resolve', '--release', 'records', '-e', 'test')

        then:
        result.code == 6
        result.err.contains('locks/test/operations/secondary.lock')
        transfers.empty
        !Files.exists(groupLock())
    }

    def 'a late wrong intrinsic identity reports the expected and actual Packages for that member'() {
        given:
        selection.members.orders.id = 'different-order'
        writeSelection()

        when:
        def result = cli('resolve', '--release', 'records', '-e', 'test')

        then:
        result.code == 6
        result.out.empty
        result.err.contains('member orders')
        result.err.contains("expected different-order:${VERSION}, found application order-service:${VERSION}")
        !result.err.contains('Verified')
        !Files.exists(root.resolve('.schelm/resolutions.properties'))
        !Files.exists(groupLock())
    }

    def 'late sibling #failure preserves the reviewed files and leaves member Models unconsumed'() {
        given:
        assert cli('resolve', '--operations', 'platform', '-e', 'test', '--write-lock').code == 0
        assert cli('resolve', '--release', 'records', '-e', 'test', '--write-lock').code == 0
        byte[] reviewed = Files.readAllBytes(groupLock())
        byte[] operator = Files.readAllBytes(operatorLock())
        Path schemas = file('schemas/test/deployments/api/retained', 'previous schemas')
        Path output = file('published/records/test/retained', 'previous output')
        root.resolve('.schelm').toFile().deleteDir()
        if (failure == 'digest') Files.writeString(root.resolve(packagePath('orders')), 'modified ZIP bytes', APPEND)
        if (failure == 'transfer') Files.delete(root.resolve(packagePath('orders')))
        if (failure == 'grant') {
            catalog.operationsProjects.secondary = [project: 'ops/secondary.yaml', profile: 'default']
            catalog.deployments.orders.operationsContext = 'secondary'
            catalog.applicationOperations = [secondary: [orders: [test: [sourceRoot: 'workloads/orders/granted', additions: true]]]]
            file('ops/secondary.yaml', project + [routes: [[fileName: 'fact.yaml', root: 'unavailable']]])
            file(CATALOG, catalog)
            file(descriptor('orders'), [deploymentId: 'orders', models: [application: model('orders')],
                operationsChanges: [test: [fragments: [[key: 'late', path: 'workloads/orders/granted/fact.yaml']]]]])
            assert cli('resolve', '--operations', 'secondary', '-e', 'test', '--write-lock').code == 0
        }
        Path secondaryPin = root.resolve('locks/test/operations/secondary.lock')
        byte[] secondary = Files.exists(secondaryPin) ? Files.readAllBytes(secondaryPin) : null

        when:
        def rejected = cli('resolve', '--release', 'records', '-e', 'test', '--write-lock')
        def inspect = cli('ops', 'inspect', '--deployment', 'api', '-e', 'test')
        def exported = cli('schemas', '--deployment', 'api', '-e', 'test')

        then:
        rejected.code == code
        rejected.out.empty
        rejected.err.contains(diagnostic)
        !rejected.err.contains('Verified')
        inspect.code == replayCode
        inspect.out.empty
        exported.code == replayCode
        exported.out.empty
        Files.readString(schemas) == 'previous schemas'
        Files.readString(output) == 'previous output'
        Files.readAllBytes(groupLock()) == reviewed
        Files.readAllBytes(operatorLock()) == operator
        secondary == null || Files.readAllBytes(secondaryPin) == secondary
        !Files.exists(root.resolve('.schelm/resolutions.properties'))

        and:
        cli('ops', 'validate', '--deployment', 'api', '-e', 'test').code == 0
        cli('resolve', '--deployment', 'preview', '-e', 'test', '--write-lock').code == 0
        Files.isRegularFile(root.resolve('locks/test/deployments/preview.lock'))

        where:
        failure    | code | replayCode | diagnostic
        'transfer' | 4    | 6          | 'member orders'
        'digest'   | 6    | 6          | 'Checksum mismatch'
        'grant'    | 4    | 4          | 'require a routed single Fact root'
    }

    def 'a group write rechecks #changed before replacing the reviewed lock'() {
        given:
        assert cli('resolve', '--release', 'records', '-e', 'test', '--write-lock').code == 0
        byte[] reviewed = Files.readAllBytes(groupLock())
        Path index = root.resolve('.schelm/resolutions.properties')
        byte[] localProof = Files.readAllBytes(index)
        // A changed locator for a pinned identity forces retrieval only when the exact ZIP is absent.
        String oldDigest = replay('test').members().orders.pair().application().product().archiveSha256()
        Files.delete(root.resolve(".schelm/packages/${oldDigest}/product.zip"))
        urlFor('orders') { exchange ->
            if (changed == 'physical paths') {
                Path input = root.resolve(model('sync'))
                Files.move(input, input.resolveSibling('underlying.yaml'))
                Files.createSymbolicLink(input, Path.of('underlying.yaml'))
            } else {
                Files.writeString(root.resolve(changed), '\n# changed during transfer\n', APPEND)
            }
            serve(exchange, root.resolve(packagePath('orders')))
        }
        writeSelection()

        when:
        def rejected = cli('resolve', '--release', 'records', '-e', 'test', '--write-lock')

        then:
        rejected.code == 3
        rejected.err.contains('changed during resolution')
        !rejected.err.contains('Verified')
        transfers == ['/orders.zip']
        Files.readAllBytes(groupLock()) == reviewed
        Files.readAllBytes(index) == localProof

        where:
        changed << [CATALOG, RELEASE, descriptor('sync'), PROJECT, 'physical paths']
    }

    private void addMember(String name, Map extra = [:]) {
        catalog.deployments[name] = [descriptor: descriptor(name), operationsContext: 'platform']
        file(descriptor(name), [deploymentId: name, models: [application: model(name)]] + extra)
    }

    private void writeSelection() {
        file(CATALOG, catalog)
        file(RELEASE, selection)
    }

    private void urlFor(String name, Closure handler) {
        server = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        server.createContext("/${name}.zip") { exchange ->
            transfers << exchange.requestURI.path
            exchange.withCloseable { handler(exchange) }
        }
        server.start()
        selection.members[name].location = "http://127.0.0.1:${server.address.port}/${name}.zip".toString()
    }

    private static void serve(exchange, Path file) {
        exchange.sendResponseHeaders(200, Files.size(file))
        Files.copy(file, exchange.responseBody)
    }

    private static String descriptor(String name) { "workloads/${name}/deployment.yaml" }
    private static String model(String name) { "workloads/${name}/application.yaml" }
    private static String packagePath(String packageKey) { "packages/${MODULES[packageKey]}-package-${VERSION}.zip" }
    private Path groupLock(String stage = 'test') { root.resolve("locks/${stage}/releases/records.lock") }
    private Path operatorLock(String stage = 'test') { root.resolve("locks/${stage}/operations/platform.lock") }

    private Path file(String name, Object content) {
        Path target = root.resolve(name)
        Files.createDirectories(target.parent)
        Files.writeString(target, content instanceof String ? content : ManifestYaml.dump(content))
    }

    private Path copy(Path source, String name) {
        Path target = root.resolve(name)
        Files.createDirectories(target.parent)
        Files.copy(source, target)
    }

    private static Properties properties(Path file) {
        def fields = new Properties()
        Files.newInputStream(file).withCloseable { fields.load(it) }
        fields
    }

    private static String sha(byte[] bytes) { HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(bytes)) }

    private boolean sameOriginal(proof, String packageKey, String id) {
        def artifact = root.resolve(packagePath(packageKey))
        def product = proof.product()
        assert product.descriptor().id() == id
        assert product.descriptor().version() == VERSION
        assert product.archiveSha256() == sha(Files.readAllBytes(artifact))
        new ZipFile(artifact.toFile()).withCloseable { zip ->
            assert proof.descriptorSha256() == sha(zip.getInputStream(zip.getEntry('package.yaml')).bytes)
            product.descriptor().jars().each { member ->
                assert product.memberDigests()[member] == sha(zip.getInputStream(zip.getEntry(member)).bytes)
            }
        }
        true
    }

    private replay(String stage) {
        def request = new GitOpsTarget(root, root.toString(), null, null, null, 'records', stage)
        CheckoutRepository.select(request, CheckoutRepository.Command.RESOLVE).release().replay()
    }

    private Map cli(String... args) {
        def out = new ByteArrayOutputStream()
        def err = new ByteArrayOutputStream()
        def code = SchelmCli.run((args.toList() + ['--checkout', root.toString()]) as String[],
            new PrintStream(out), new PrintStream(err), [:])
        [code: code, out: out.toString('UTF-8'), err: err.toString('UTF-8')]
    }

    private Map executable(String... args) {
        Path out = root.resolve('stdout.txt')
        Path err = root.resolve('stderr.txt')
        def process = new ProcessBuilder(JourneyJava.command() + ['-jar', System.getProperty('schelm.cli.jar')] +
            args.toList() + ['--checkout', root.toString()]).directory(root.toFile())
            .redirectOutput(out.toFile()).redirectError(err.toFile()).start()
        try {
            assert process.waitFor(45, TimeUnit.SECONDS): 'CLI did not exit'
            [code: process.exitValue(), out: Files.readString(out), err: Files.readString(err)]
        } finally {
            if (process.alive) process.destroyForcibly()
        }
    }
}
