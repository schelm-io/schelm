// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import groovy.json.JsonSlurper
import groovy.yaml.YamlBuilder
import io.schelm.targets.yaml.ManifestYaml
import groovy.yaml.YamlSlurper
import spock.lang.Issue
import spock.lang.See
import spock.lang.Tag
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** The ordinary executable in separate GitOps/caller directories, without test-only extraction. */
class SchemaExportSpec extends Specification {
    @TempDir Path temporary
    Path checkout
    Path caller
    String prefix = 'META-INF/schelm/json-schema/'

    void prepare(String application = 'order') {
        checkout = Files.createDirectory(temporary.resolve('GitOps ' + application))
        caller = Files.createDirectory(temporary.resolve('caller'))
        Path source = Path.of(System.getProperty('schelm.cli.fixtures'), application)
        ResolvedFixture.copyConfig(source, checkout)
        ['models', 'packages'].each { name -> ResolvedFixture.copyTree(source.resolve(name), checkout.resolve(name)) }
    }

    Map invoke(List<String> arguments) {
        def java = System.getProperty('schelm.cli.java')
        def options = Boolean.getBoolean('schelm.cli.test.stockJvm') ? [] : ['-XX:TieredStopAtLevel=1']
        def process = new ProcessBuilder([java] + options + ['-jar', System.getProperty('schelm.cli.jar')] + arguments)
                .directory(caller.toFile()).redirectOutput(caller.resolve('stdout').toFile())
                .redirectError(caller.resolve('stderr').toFile())
        process.environment().remove('SCHELM_VERBOSITY')
        def child = process.start()
        child.outputStream.close()
        assert child.waitFor(60, TimeUnit.SECONDS)
        [status: child.exitValue(), out: Files.readString(caller.resolve('stdout')), err: Files.readString(caller.resolve('stderr'))]
    }

    Map command(String verb, List<String> extra = []) {
        invoke([verb, '--checkout', checkout.toString()] + (extra.contains('-s') ? [] : ['-s', 'test']) + extra)
    }

    private Path schemaOutput(String id = 'acme-order', String stage = 'test') {
        checkout.resolve("schemas/${stage}/deployments/${id}")
    }

    private Path opsOutput(String id = 'acme-order', String stage = 'prod') {
        checkout.resolve("ops-schemas/${stage}/deployments/${id}")
    }

    private Map project() {
        new YamlSlurper().parse(checkout.resolve('ops.schelm.yaml').toFile()) as Map
    }

    private static void writeYaml(Path path, Map value) {
        Files.writeString(path, ManifestYaml.dump(value))
    }

    void resolve() { def result = command('resolve'); assert result.status == 0 : result.err }

    Path deploymentDescriptor(String name, Closure customize = { }) {
        Map descriptor = new YamlSlurper().parse(checkout.resolve('schelm.yaml').toFile()) as Map
        descriptor.deploymentId = name
        customize.call(descriptor)
        def contents = new YamlBuilder()
        contents.call(descriptor)
        Path directory = Files.createDirectories(checkout.resolve("deployments/${name}"))
        Path source = Files.writeString(directory.resolve('schelm.yaml'), contents.toString())
        Path config = checkout.resolve('schelm-repo.yaml')
        Map catalog = new YamlSlurper().parse(config.toFile())
        catalog.operationsProjects = catalog.operationsProjects ?: [default: [project: 'ops.schelm.yaml']]
        catalog.deployments = catalog.deployments ?: [('acme-order'): [descriptor: 'schelm.yaml', operationsContext: 'default']]
        catalog.deployments[name] = [descriptor: checkout.relativize(source).toString(), operationsContext: 'default']
        writeYaml(config, catalog)
        source
    }

    Map digests(Path directory) {
        Files.walk(directory).withCloseable { paths -> paths.filter { Files.isRegularFile(it) }.toList().collectEntries { path ->
            [(directory.relativize(path).toString()): HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(Files.readAllBytes(path)))]
        } }
    }

    Map<String, byte[]> unzip(byte[] bytes) {
        def result = [:]
        new ZipInputStream(new ByteArrayInputStream(bytes)).withCloseable { zip ->
            for (def entry = zip.nextEntry; entry != null; entry = zip.nextEntry) {
                if (!entry.directory) result[entry.name] = zip.readAllBytes()
            }
        }
        result
    }
    byte[] zip(Map<String, byte[]> entries) {
        def bytes = new ByteArrayOutputStream()
        new ZipOutputStream(bytes).withCloseable { output -> entries.each { name, value ->
            output.putNextEntry(new ZipEntry(name)); output.write(value); output.closeEntry()
        } }
        bytes.toByteArray()
    }

    def '#application exports exact selected bytes and resolves all current modelines without evaluating Models'() {
        given:
        prepare(application)
        def descriptor = new YamlSlurper().parseText(Files.readString(checkout.resolve('schelm.yaml')))
        // Deliberately invalid code and absent inputs must be irrelevant to schema export.
        Files.writeString(checkout.resolve(project().stages.test.environment), "throw new AssertionError('MODEL_EVALUATED')\ninvalid Groovy !!!")
        Files.delete(checkout.resolve(descriptor.models.application))
        resolve()
        def before = digests(checkout)

        when:
        def result = command('schemas')

        then:
        result.status == 0
        result.out.empty
        !result.err.contains('MODEL_EVALUATED')
        def exported = schemaOutput(descriptor.deploymentId)
        Files.isDirectory(exported)
        digests(checkout).findAll { !it.key.startsWith('schemas/') } == before
        [descriptor.applicationPackage, project().profiles.default.package].each { selection ->
            def product = unzip(Files.readAllBytes(checkout.resolve(selection.location)))
            def contract = new YamlSlurper().parseText(new String(product['package.yaml'], 'UTF-8'))
            contract.roots.values().each { root ->
                (root.schemas ?: []).each { name ->
                    assert Files.readAllBytes(exported.resolve(name)) == unzip(product[root.jar])[prefix + name]
                }
            }
        }
        ['io.schelm.cli.GitOpsRepository.schema.json', 'io.schelm.cli.GitOpsDescriptor.schema.json', 'io.schelm.api.FactAssignments.builder-body.schema.json',
         'io.schelm.api.KafkaDeploymentInput.schema.json', 'io.schelm.api.KafkaDeploymentInput.builder-body.schema.json'].each { name ->
            new ZipFile(System.getProperty('schelm.cli.jar')).withCloseable { executable ->
                assert executable.getInputStream(executable.getEntry(prefix + name)).bytes == Files.readAllBytes(exported.resolve(name))
            }
        }
        // Actual copied source modelines resolve to the generated directory after fixture preparation.
        def stage = checkout.resolve(project().stages.prod.environment)
        String reference = Files.readAllLines(stage).first().substring('# $schema: '.length())
        Files.exists(stage.parent.resolve(reference).normalize())
        def originalApplication = Path.of(System.getProperty('schelm.cli.fixtures'), application, descriptor.models.application)
        String appRef = Files.readAllLines(originalApplication).first().substring('# $schema: '.length())
        Files.exists(checkout.resolve(descriptor.models.application).parent.resolve(appRef).normalize())
        String descriptorRef = Files.readAllLines(checkout.resolve('schelm.yaml')).first().substring('# $schema: '.length())
        Files.exists(checkout.resolve(descriptorRef))

        when:
        def previous = digests(checkout)
        // Every entry belongs to the generated directory, regardless of extension or nesting.
        Files.writeString(exported.resolve('notes.txt'), 'discarded generated content')
        Files.createDirectories(exported.resolve('old/nested'))
        Files.writeString(exported.resolve('old/nested/stale.json'), 'discarded generated content')
        def repeated = command('schemas', ['-q'])

        then:
        repeated.status == 0
        repeated.out.empty
        repeated.err.empty
        digests(checkout) == previous

        where:
        application << ['order', 'worker']
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#editor-support-for-scoped-defaults')
    @Issue('https://github.com/schelm-io/schelm/issues/147')
    def 'warn about scoped editor limits while preserving original schema export'() {
        given:
        prepare()
        resolve()
        def ordinary = command('schemas')
        assert ordinary.status == 0 : ordinary.err
        assert !ordinary.err.contains('Scoped Application editor support')
        def original = digests(schemaOutput())

        and:
        Path catalogFile = checkout.resolve('schelm-repo.yaml')
        Map catalog = new YamlSlurper().parse(catalogFile.toFile())
        catalog.operationsProjects = [default: [project: 'ops.schelm.yaml']]
        catalog.deployments = ['acme-order': [descriptor: 'schelm.yaml', operationsContext: 'default', scope: 'fulfillment']]
        catalog.scopes = [fulfillment: [defaults: 'defaults.yaml']]
        writeYaml(catalogFile, catalog)
        Files.writeString(checkout.resolve('defaults.yaml'), '{}\n')

        when:
        def scoped = command('schemas')
        def operations = invoke(['ops', 'schemas', '--checkout', checkout.toString(), '-s', 'test'])

        then:
        scoped.status == 0
        scoped.out.empty
        scoped.err.contains('The service uses the original complete Model schema')
        scoped.err.contains('Template schemas and a partial service view are unavailable')
        scoped.err.contains('Defaults can supply fields that the editor marks as missing')
        digests(schemaOutput()) == original
        operations.status == 0
        !operations.err.contains('Scoped Application editor support')
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#operations-workbench')
    @Issue('https://github.com/schelm-io/schelm/issues/116')
    def 'author and validate Operations with a shared Operations pin and no Application archive'() {
        given:
        prepare()
        assert command('resolve', ['--operations', 'default', '-s', 'prod', '--write-lock']).status == 0
        assert command('resolve', ['-s', 'prod', '--write-lock']).status == 0
        def descriptor = new YamlSlurper().parse(checkout.resolve('schelm.yaml').toFile())
        Path environment = checkout.resolve(project().stages.prod.environment)
        def original = Files.readAllBytes(environment)
        Files.delete(checkout.resolve(descriptor.models.application))
        Files.delete(checkout.resolve(descriptor.applicationPackage.location))
        def appHash = Files.readAllLines(checkout.resolve('locks/prod/deployments/acme-order.lock'))
            .find { it.startsWith('application.sha256=') }.split('=')[1]
        Files.delete(checkout.resolve(".schelm/packages/${appHash}/product.zip"))
        Path settings = Files.createDirectories(checkout.resolve('.vscode')).resolve('settings.json')
        Files.writeString(settings, '{"editor.tabSize": 2}')
        Path idea = Files.createDirectories(checkout.resolve('.idea')).resolve('jsonSchemas.xml')
        Files.writeString(idea, '<project/>')

        when:
        def beforeValidation = digests(checkout)
        def validated = invoke(['ops', 'validate', checkout.toString(), '-s', 'prod'])

        then:
        validated.status == 0
        def report = new YamlSlurper().parseText(validated.out)
        report.validated == 'operations'
        report.stage == 'prod'
        report.operationsProfile == 'default'
        report.factKeys == ['auditDatabase', 'database', 'messaging', 'network', 'vault']
        digests(checkout) == beforeValidation

        when:
        Files.delete(environment)
        def template = invoke(['ops', 'template', checkout.toString(), '-s', 'prod'])

        then:
        template.status == 0
        def created = Files.readString(environment)
        created.contains('OpsEnvironment.builder-body.schema.json')
        new YamlSlurper().parseText(created) == [:]
        when:
        def collision = invoke(['ops', 'template', checkout.toString(), '-s', 'prod'])

        then:
        collision.status == 3
        Files.readString(environment) == created

        when:
        Files.write(environment, original)
        def exported = invoke(['ops', 'schemas', checkout.toString(), '-s', 'prod'])
        def output = opsOutput()
        def beforeEditors = digests(checkout)
        def vscode = invoke(['ops', 'ide', checkout.toString(), '-s', 'prod', '--editor', 'vscode'])
        def ideaMapping = invoke(['ops', 'ide', checkout.toString(), '-s', 'prod', '--editor', 'intellij'])

        then:
        exported.status == 0
        def schema = 'io.schelm.ops.OpsEnvironment.builder-body.schema.json'
        Files.isRegularFile(output.resolve(schema))
        vscode.status == 0
        vscode.out.contains("File: ${project().stages.prod.environment}\n"
            + "# yaml-language-server: \$schema=../ops-schemas/prod/deployments/acme-order/${schema}")
        ideaMapping.status == 0
        ideaMapping.out.contains("Schema file: ops-schemas/prod/deployments/acme-order/${schema}")
        ideaMapping.out.contains("File: ${project().stages.prod.environment}")
        digests(checkout) == beforeEditors
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#operations-workbench')
    @Issue('https://github.com/schelm-io/schelm/issues/144')
    def 'a standalone context resolves and validates with only the finished Operator archive'() {
        given:
        prepare()
        Path source = Path.of(System.getProperty('schelm.cli.fixtures'), 'order')
        Path appPin = checkout.resolve('locks/prod/deployments/acme-order.lock')
        Files.createDirectories(appPin.parent)
        Files.copy(source.resolve('locks/prod/deployments/acme-order.lock'), appPin)
        byte[] reviewed = Files.readAllBytes(appPin)
        Path deployment = checkout.resolve('schelm.yaml')
        def descriptor = new YamlSlurper().parse(deployment.toFile())
        Files.delete(checkout.resolve(descriptor.applicationPackage.location))
        Files.delete(checkout.resolve(descriptor.models.application))
        Files.delete(deployment)
        Path archive = checkout.resolve(project().profiles.default.package.location)
        writeYaml(checkout.resolve('schelm-repo.yaml'), [
            deployments: [:], operationsProjects: [default: [project: 'ops.schelm.yaml']],
            stages: [prod: [production: true]]
        ])
        def context = ['--checkout', checkout.toString(), '--operations', 'default', '-s', 'prod']
        def pin = checkout.resolve('locks/prod/operations/default.lock')

        when:
        def missing = invoke(['ops', 'validate'] + context)
        def refused = invoke(['resolve'] + context)
        def resolved = invoke(['resolve', '--write-lock'] + context)

        then:
        missing.status == 6
        missing.err.contains('locks/prod/operations/default.lock')
        refused.status == 6
        refused.err.contains('locks/prod/operations/default.lock')
        resolved.status == 0
        resolved.err.contains('locks/prod/operations/default.lock')
        def properties = new Properties()
        pin.toFile().withReader('UTF-8') { properties.load(it); true }
        properties['lockFormat'] == '1'
        properties['scope'] == 'operations'
        properties['target'] == 'default'
        properties['stage'] == 'prod'
        properties['operations.profile'] == 'default'
        properties['operations.id'] == 'reference-ops'
        properties['operations.sha256'] == HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(Files.readAllBytes(archive)))
        Files.readAllBytes(appPin) == reviewed

        when:
        Files.delete(archive)
        def before = digests(checkout)
        def validated = invoke(['ops', 'validate'] + context)
        def exported = invoke(['ops', 'schemas'] + context)

        then:
        validated.status == 0
        new YamlSlurper().parseText(validated.out) == [validated: 'operations', stage: 'prod',
            operationsProfile: 'default', factKeys: ['auditDatabase', 'database', 'messaging', 'network', 'vault']]
        exported.status == 0
        Files.isRegularFile(checkout.resolve('ops-schemas/prod/operations/default/associations.yaml'))
        digests(checkout).findAll { !it.key.startsWith('ops-schemas/') } == before

        when:
        Files.writeString(pin, Files.readString(pin).replace('operations.profile=default', 'operations.profile=other'))
        before = digests(checkout)
        def rejected = invoke(['ops', 'validate'] + context)

        then:
        rejected.status == 6
        rejected.err.contains('operations.profile')
        rejected.err.contains('locks/prod/operations/default.lock')
        digests(checkout) == before
        Files.readAllBytes(appPin) == reviewed
    }

    def 'template rejects #shape without creating an authored file'() {
        given:
        prepare()
        def descriptor = new YamlSlurper().parse(checkout.resolve('schelm.yaml').toFile())
        Path archive = checkout.resolve(project().profiles.default.package.location)
        def product = unzip(Files.readAllBytes(archive))
        def contract = new YamlSlurper().parseText(new String(product['package.yaml'], 'UTF-8'))
        def owner = contract.roots.environment.jar
        def resource = prefix + contract.roots.environment.schemas.find { it.endsWith('.builder-body.schema.json') }
        def entries = unzip(product[owner])
        def schema = new JsonSlurper().parse(entries[resource]) as Map
        if (shape == 'a schema outside the root declaration') {
            contract.roots.environment.schemas.remove(resource.substring(prefix.length()))
            def yaml = new YamlBuilder()
            yaml.call(contract)
            product['package.yaml'] = yaml.toString().getBytes('UTF-8')
        } else {
            schema.allOf = [['$ref': schema.remove('$ref')]]
            entries[resource] = groovy.json.JsonOutput.toJson(schema).getBytes('UTF-8')
            product[owner] = zip(entries)
        }
        Files.write(archive, zip(product))
        assert command('resolve', ['--operations', 'default', '-s', 'prod', '--write-lock']).status == 0
        Files.delete(checkout.resolve(project().stages.prod.environment))
        def before = digests(checkout)

        when:
        def result = invoke(['ops', 'template', checkout.toString(), '-s', 'prod'])

        then:
        result.status == 6
        result.out.empty
        result.err.contains(diagnosis)
        digests(checkout) == before

        where:
        shape                                  | diagnosis
        'a schema outside the root declaration' | 'Schema resource is not declared for the selected root'
        'an ambiguous schema root'             | 'Unsupported Operations skeleton shape'
    }

    def 'actual packaged KlumAST projections use self-contained definition references'() {
        given:
        def resources = [:]
        ['order', 'worker'].each { application ->
            Files.list(Path.of(System.getProperty('schelm.cli.fixtures'), application, 'schemas/test/deployments/' + (application == 'order' ? 'acme-order' : 'acme-worker'))).withCloseable { paths ->
                paths.filter { it.toString().endsWith('.schema.json') }.forEach { path -> resources[path.fileName.toString()] = Files.readAllBytes(path) }
            }
        }
        int references = 0

        expect:
        !resources.empty
        resources.each { name, bytes ->
            def schema = new JsonSlurper().parse(bytes)
            assert schema['$schema'] == 'https://json-schema.org/draft/2020-12/schema'
            assert schema['$defs'] instanceof Map
            assert schema['$ref'].startsWith('#/$defs/')
            Closure census
            census = { value ->
                if (value instanceof Map) {
                    assert !value.keySet().any { it in ['$id', '$anchor', '$dynamicRef', '$dynamicAnchor', '$recursiveRef', '$recursiveAnchor'] }
                    if (value.containsKey('$ref')) {
                        String ref = value['$ref']
                        assert ref.startsWith('#/$defs/')
                        String token = URI.create(ref).fragment.substring('/$defs/'.length()).replace('~1', '/').replace('~0', '~')
                        assert schema['$defs'][token] instanceof Map
                        references++
                    }
                    value.values().each { census(it) }
                } else if (value instanceof List) value.each { census(it) }
            }
            census(schema)
        }
        references > resources.size()
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#package-pins-and-stage-policy')
    @Issue('https://github.com/schelm-io/schelm/issues/144')
    def 'test resolves with local evidence while production uses two reviewed pins'() {
        given:
        prepare()

        when:
        def test = command('resolve')
        def staging = command('schemas')
        def required = command('resolve', ['-s', 'prod'])

        then:
        [test.status, staging.status, required.status] == [0, 0, 6]
        test.err.count('local selection') == 2
        staging.out.empty
        required.err.contains('locks/prod/deployments/acme-order.lock')
        !Files.exists(checkout.resolve('locks'))

        when:
        def operator = command('resolve', ['--operations', 'default', '-s', 'prod', '--write-lock'])
        def pin = checkout.resolve('locks/prod/operations/default.lock')
        byte[] reviewed = Files.readAllBytes(pin)
        def application = command('resolve', ['-s', 'prod', '--write-lock'])
        def replay = command('schemas', ['-s', 'prod'])

        then:
        [operator.status, application.status, replay.status] == [0, 0, 0]
        operator.err.contains('lock locks/prod/operations/default.lock')
        !operator.err.contains('Verified application')
        application.err.contains('lock locks/prod/deployments/acme-order.lock')
        application.err.contains('lock locks/prod/operations/default.lock')
        Files.readAllBytes(pin) == reviewed
        !Files.exists(checkout.resolve('locks/test'))
        Files.isRegularFile(schemaOutput('acme-order', 'prod').resolve('associations.yaml'))
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/docs/contracts/independent-operations.md#upgrade-a-shared-operations-package')
    @Issue('https://github.com/schelm-io/schelm/issues/144')
    def 'upgrade one shared Operations pin and admit each deployment independently'() {
        given:
        prepare('api-service')
        List<String> stage = ['-s', 'dev']
        String backendId = 'backend', store = 'store'
        Path backendDescriptor = checkout.resolve('schelm.yaml')
        Path projectPath = checkout.resolve('ops.schelm.yaml')
        Map operationsProject = new YamlSlurper().parse(projectPath.toFile())
        operationsProject.stages.dev = operationsProject.stages.remove('test')
        writeYaml(projectPath, operationsProject)
        Map backend = new YamlSlurper().parse(backendDescriptor.toFile())
        backend.deploymentId = backendId
        writeYaml(backendDescriptor, backend)
        Path source = Path.of(System.getProperty('schelm.cli.fixtures'), 'sync-service')
        Path storeArchive = checkout.resolve('packages/sync-service-package-0.1.0-SNAPSHOT.zip')
        Files.copy(source.resolve('packages/sync-service-package-0.1.0-SNAPSHOT.zip'), storeArchive)
        Path marker = temporary.resolve('store-model-executed')
        Files.writeString(checkout.resolve('models/store-trap.groovy'),
            "new File('${marker}').text = 'executed'\nthrow new AssertionError('STORE_MODEL_EXECUTED')\n")
        Map storeDescriptor = new YamlSlurper().parse(source.resolve('schelm.yaml').toFile())
        storeDescriptor.deploymentId = store
        storeDescriptor.models.application = 'models/store-trap.groovy'
        storeDescriptor.render.output = 'published/store'
        writeYaml(checkout.resolve('store.schelm.yaml'), storeDescriptor)
        writeYaml(checkout.resolve('schelm-repo.yaml'), [
            deployments: [(backendId): [descriptor: 'schelm.yaml', operationsContext: 'platform'],
                          (store): [descriptor: 'store.schelm.yaml', operationsContext: 'platform']],
            operationsProjects: [platform: [project: 'ops.schelm.yaml']],
            stages: [dev: [production: false, lock: 'required']]
        ])
        Map core = compileContract('CoreFacts', 'String')
        Map extra = compileContract('StoreFacts', 'String')
        Path backendArchive = checkout.resolve('packages/api-service-package-0.1.0-SNAPSHOT.zip')
        requireContracts(backendArchive, [core])
        requireContracts(storeArchive, [core, extra])
        List applicationDigests = [backendArchive, storeArchive].collect { sha256(Files.readAllBytes(it)) }
        selectOperator('1.8.0', [core, extra])
        def initialOperator = command('resolve', stage + ['--operations', 'platform', '--write-lock', '--stacktrace'])
        assert initialOperator.status == 0 : initialOperator.err
        [backendId, store].each { id ->
            def initialApplication = command('resolve', stage + ['--deployment', id, '--write-lock', '--stacktrace'])
            assert initialApplication.status == 0 : initialApplication.err
        }
        Path lockRoot = checkout.resolve('locks/dev')
        Map originals = digests(lockRoot)
        Map apps = originals.findAll { path, sha -> path.startsWith('deployments/') }
        Path storePath = checkout.resolve('store.schelm.yaml')
        Map selections = [backendId: Files.readAllBytes(backendDescriptor), store: Files.readAllBytes(storePath)]

        when:
        String upgraded = selectOperator('1.8.1', [core, extra])
        def stale = [backendId, store].collect { id -> command('resolve', stage + ['--deployment', id]) }

        then:
        stale.every {
            it.status == 6 && it.err.contains('locks/dev/operations/platform.lock') && it.err.contains('operations.version')
        }
        digests(lockRoot) == originals

        when:
        def update = command('resolve', stage + ['--operations', 'platform', '--write-lock'])
        Map changed = digests(lockRoot)
        def admissions = [backendId, store].collect { id ->
            assert command('resolve', stage + ['--deployment', id]).status == 0
            def target = new GitOpsTarget(checkout, null, null, id, null, null, 'dev')
            CheckoutRepository.select(target, CheckoutRepository.Command.SCHEMAS).selected().cached()
        }

        then:
        update.status == 0
        update.err.contains("SHA-256 ${upgraded}")
        changed.keySet() == originals.keySet()
        changed.findAll { path, sha -> sha != originals[path] }.keySet() == ['operations/platform.lock'] as Set
        admissions.every {
            def admitted = it.operations().product()
            admitted.descriptor().version() == '1.8.1' && admitted.archiveSha256() == upgraded &&
                admitted.memberDigests()[core.member] == core.sha256 && admitted.memberDigests()[extra.member] == extra.sha256
        }
        admissions*.application().collect { it.lock().toString() } ==
            ["locks/dev/deployments/${backendId}.lock".toString(), "locks/dev/deployments/${store}.lock".toString()]
        def admittedApplications = admissions*.application()*.product()
        admittedApplications*.archiveSha256() == applicationDigests
        admittedApplications.every { it.descriptor().requiresContracts()[core.id].sha256 == core.sha256 }
        admittedApplications[1].descriptor().requiresContracts()[extra.id].sha256 == extra.sha256

        when:
        String incompatibleOperator = selectOperator('1.8.2', [core, compileContract('StoreFacts', 'int')])
        def written = command('resolve', stage + ['--operations', 'platform', '--write-lock'])
        def compatible = command('resolve', stage + ['--deployment', backendId])
        def incompatible = command('resolve', stage + ['--deployment', store])
        Path output = Files.createDirectories(checkout.resolve('published/store/dev')).resolve('application.yaml')
        Files.writeString(output, 'prior: complete\n')
        Map previousOutput = digests(output.parent)
        def render = command('render', stage + ['--deployment', store])

        then:
        written.status == 0
        written.err.contains("SHA-256 ${incompatibleOperator}")
        compatible.status == 0
        incompatible.status == 6
        incompatible.err.contains('different contract digest')
        render.status == 6
        render.err.contains('[LOCK]')
        render.err.contains('different contract digest')
        render.out.empty
        !Files.exists(marker)
        digests(output.parent) == previousOutput
        digests(lockRoot).findAll { path, sha -> path.startsWith('deployments/') } == apps
        Files.readAllBytes(backendDescriptor) == selections.backendId
        Files.readAllBytes(storePath) == selections.store
    }

    private Map compileContract(String name, String returnType) {
        Path directory = Files.createTempDirectory(temporary, 'original-contract-')
        Path source = Files.writeString(directory.resolve(name + '.java'),
            "package documentary; public interface ${name} { ${returnType} endpoint(); }")
        assert javax.tools.ToolProvider.systemJavaCompiler.run(null, null, null, '-g:none',
            '-d', directory.toString(), source.toString()) == 0
        String entry = "documentary/${name}.class"
        byte[] bytes = zip([(entry): Files.readAllBytes(directory.resolve(entry))])
        [id: name, type: "documentary.${name}".toString(), artifact: "documentary:${name}:1.0".toString(),
         member: "lib/${name}-1.0.jar".toString(), bytes: bytes, sha256: sha256(bytes)]
    }

    private void requireContracts(Path archive, List<Map> contracts) {
        def entries = unzip(Files.readAllBytes(archive))
        Map descriptor = new YamlSlurper().parseText(new String(entries['package.yaml'], 'UTF-8'))
        Map required = contracts.collectEntries { [(it.id): [artifact: it.artifact, types: [it.type], sha256: it.sha256]] }
        descriptor.requiresContracts = (descriptor.requiresContracts ?: [:]) + required
        entries['package.yaml'] = ManifestYaml.dump(descriptor).getBytes('UTF-8')
        entries.remove('metadata/sbom.cdx.json')
        Files.write(archive, zip(entries))
    }

    private String selectOperator(String version, List<Map> contracts) {
        Path packageDir = checkout.resolve('packages')
        def entries = unzip(Files.readAllBytes(packageDir.resolve('ops-package-0.1.0-SNAPSHOT.zip')))
        Map descriptor = new YamlSlurper().parseText(new String(entries['package.yaml'], 'UTF-8'))
        descriptor.version = version
        descriptor.jars.addAll(contracts*.member)
        Map offered = contracts.collectEntries { [(it.id): [artifact: it.artifact, types: [it.type], jar: it.member]] }
        descriptor.providesContracts = (descriptor.providesContracts ?: [:]) + offered
        contracts.each { entries[it.member] = it.bytes }
        entries['package.yaml'] = ManifestYaml.dump(descriptor).getBytes('UTF-8')
        entries.remove('metadata/sbom.cdx.json')
        String archive = "ops-${version}.zip"
        byte[] sealed = zip(entries)
        Files.write(packageDir.resolve(archive), sealed)
        Path projectPath = checkout.resolve('ops.schelm.yaml')
        Map updated = project()
        updated.profiles.default.package.version = version
        updated.profiles.default.package.location = "packages/${archive}".toString()
        writeYaml(projectPath, updated)
        sha256(sealed)
    }

    private static String sha256(byte[] bytes) {
        HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(bytes))
    }

    def 'a shared Operations pin may sit under a related deployment but cannot enter a foreign deployment'() {
        given:
        prepare()
        deploymentDescriptor('orders')
        deploymentDescriptor('billing')
        Path catalog = checkout.resolve('schelm-repo.yaml')
        Map config = new YamlSlurper().parse(catalog.toFile())
        config.operationsProjects.billing = [project: 'ops.schelm.yaml']
        config.deployments.billing.operationsContext = 'billing'
        config.lockDirectory = 'deployments/orders/pins'
        writeYaml(catalog, config)
        def options = ['--operations', 'default', '--write-lock']

        when:
        def written = command('resolve', options)

        then:
        written.status == 0
        Path pin = checkout.resolve('deployments/orders/pins/test/operations/default.lock')
        Files.isRegularFile(pin)

        when:
        byte[] reviewed = Files.readAllBytes(pin)
        config.lockDirectory = 'deployments/billing/pins'
        writeYaml(catalog, config)
        def blocked = command('resolve', options)

        then:
        blocked.status == 3
        blocked.err.contains('[OUTPUT_PROTECTION]')
        Files.readAllBytes(pin) == reviewed
        !Files.exists(checkout.resolve('deployments/billing/pins'))
    }

    def 'schemas requires explicit resolve and cannot fetch missing local pinned products'() {
        given:
        prepare()

        when:
        def missingLock = command('schemas')

        then:
        missingLock.status == 6
        missingLock.out.empty
        missingLock.err.contains('[LOCK]')
        !Files.exists(checkout.resolve('locks'))
        !Files.exists(checkout.resolve('schemas'))

        when:
        resolve()
        Files.walk(checkout.resolve('.schelm/packages')).withCloseable { paths -> paths.filter { it.fileName.toString() == 'product.zip' }.forEach { Files.delete(it) } }
        def missingArchive = command('schemas')

        then:
        missingArchive.status == 6
        missingArchive.out.empty
        missingArchive.err.contains('[LOCK]')
        !Files.exists(checkout.resolve('schemas'))
    }

    def 'a named deployment cannot replace the root deployment schema output'() {
        given:
        prepare()
        resolve()
        assert command('schemas').status == 0
        Path schemas = schemaOutput()
        Files.writeString(schemas.resolve('root.marker'), 'prior root schema output')
        deploymentDescriptor('orders') { it.render.output = 'schemas' }
        def selection = ['--deployment', 'orders']
        assert command('resolve', selection).status == 0
        def before = digests(checkout)

        when:
        def result = command('render', selection + ['-s', 'test'])

        then:
        result.status == 3
        result.out.empty
        result.err.contains('[OUTPUT_PROTECTION]')
        digests(checkout) == before
    }

    def 'an invalid neighboring #source blocks both publications while stdout still renders'() {
        given:
        prepare()
        deploymentDescriptor('orders')
        def selection = ['--deployment', 'orders']
        def stage = selection + ['-s', 'test']
        String output = checkout.resolve('deployments/orders/rendered').toString()
        assert command('resolve', selection).status == 0
        assert command('render', stage + ['-o', output]).status == 0
        assert command('schemas', selection).status == 0
        Files.writeString(Path.of(output).resolve('retained.marker'), 'prior rendered output')
        Files.writeString(schemaOutput('orders').resolve('retained.marker'), 'prior schema output')
        Path billing = deploymentDescriptor('billing')
        if (source == 'project') {
            Path config = checkout.resolve('schelm-repo.yaml')
            Map catalog = new YamlSlurper().parse(config.toFile())
            catalog.operationsProjects.billing = [project: 'billing-ops.schelm.yaml']
            catalog.deployments.billing.operationsContext = 'billing'
            writeYaml(config, catalog)
        }
        Path invalid = source == 'descriptor' ? billing : checkout.resolve('billing-ops.schelm.yaml')
        Files.writeString(invalid, 'unknownMember: confidential-fixture-value\n')
        def before = digests(checkout)

        when:
        def rendered = command('render', stage + ['-o', output])
        def afterRender = digests(checkout)
        def schemas = command('schemas', selection)
        def afterSchemas = digests(checkout)
        def stdout = command('render', stage)

        then:
        [rendered, schemas].every {
            it.status == 3 && it.out.empty && it.err.contains('[OUTPUT_PROTECTION]') &&
                it.err.contains(diagnosedPath) &&
                !it.err.contains('confidential-fixture-value')
        }
        afterRender == before
        afterSchemas == before
        stdout.status == 0
        !stdout.out.empty
        digests(checkout) == before

        where:
        source       | diagnosedPath
        'descriptor' | 'deployments/billing/schelm.yaml'
        'project'    | 'billing-ops.schelm.yaml'
    }

    def 'missing packaged Environment schema reports exact owner without falling back to an unrelated JAR'() {
        given:
        prepare()
        Path archive = checkout.resolve('packages/ops-package-0.1.0-SNAPSHOT.zip')
        def product = unzip(Files.readAllBytes(archive))
        def contract = new YamlSlurper().parseText(new String(product['package.yaml'], 'UTF-8'))
        def owner = contract.roots.environment.jar
        String missing = contract.roots.environment.schemas.find { it.endsWith('.builder-body.schema.json') }
        def entries = unzip(product[owner])
        entries.remove(prefix + missing)
        product[owner] = zip(entries)
        Files.write(archive, zip(product))
        resolve()
        Files.createDirectories(schemaOutput())
        Files.writeString(schemaOutput().resolve('old.schema.json'), '{}')
        def before = digests(checkout)

        when:
        def result = command('schemas')

        then:
        result.status == 6
        result.out.empty
        result.err.contains('Missing declared schema')
        result.err.contains('reference-ops:0.1.0-SNAPSHOT')
        result.err.contains(owner)
        result.err.contains(missing)
        digests(checkout) == before
    }

    def 'packaged schema conflict safely reports both owners and preserves previous output'() {
        given:
        prepare()
        String conflict = 'io.schelm.order.OrderApplication.schema.json'
        ['order', 'ops'].each { name ->
            Path archive = checkout.resolve('packages/' + name + '-package-0.1.0-SNAPSHOT.zip')
            def product = unzip(Files.readAllBytes(archive))
            def contract = new YamlSlurper().parseText(new String(product['package.yaml'], 'UTF-8'))
            if (name == 'order') {
                contract.id = 'order-service\nFORGED'
            } else {
                def owner = contract.roots.environment.jar
                contract.roots.environment.schemas.add(conflict)
                def entries = unzip(product[owner])
                entries[prefix + conflict] = '{}'.bytes
                product[owner] = zip(entries)
            }
            def builder = new YamlBuilder()
            builder.call(contract)
            product['package.yaml'] = builder.toString().getBytes('UTF-8')
            Files.write(archive, zip(product))
        }
        Path descriptor = checkout.resolve('schelm.yaml')
        Files.writeString(descriptor, Files.readString(descriptor).replace('id: order-service', 'id: "order-service\\nFORGED"'))
        resolve()
        Files.createDirectories(schemaOutput())
        Files.writeString(schemaOutput().resolve('old.schema.json'), '{}')
        def before = digests(checkout)

        when:
        def result = command('schemas')

        then:
        result.status == 6
        result.out.empty
        result.err.contains('Schema output conflicts')
        result.err.contains('reference-ops:0.1.0-SNAPSHOT')
        result.err.contains('order-service\\u000aFORGED:0.1.0-SNAPSHOT')
        !result.err.contains('\nFORGED')
        result.err.contains(conflict)
        digests(checkout) == before
    }

    def 'schema publication cleanup failure retains the complete new directory and fatal status'() {
        given:
        prepare()
        ResolvedFixture.copyState(Path.of(System.getProperty('schelm.cli.fixtures'), 'order'), checkout)
        Path output = Files.createDirectories(schemaOutput())
        Path backup = output.resolveSibling('.acme-order.schelm-backup')
        Files.writeString(output.resolve('old.txt'), 'old generated output')
        Files.setPosixFilePermissions(output, PosixFilePermissions.fromString('r-x------'))

        when:
        def result = command('schemas')

        then:
        result.status == 21
        result.out.empty
        result.err.contains('[CLEANUP_BACKUP]')
        result.err.contains('new destination is complete')
        Files.exists(output.resolve('io.schelm.cli.GitOpsDescriptor.schema.json'))
        Files.readString(backup.resolve('old.txt')) == 'old generated output'
        !Files.exists(output.resolveSibling('.acme-order.schelm-staging'))

        cleanup:
        [output, backup].findAll { Files.isDirectory(it) }.each {
            Files.setPosixFilePermissions(it, PosixFilePermissions.fromString('rwx------'))
        }
    }

    def 'conflicting schema output preserves authored inputs and prior output: #collision'() {
        given:
        prepare()
        ResolvedFixture.copyState(Path.of(System.getProperty('schelm.cli.fixtures'), 'order'), checkout)
        switch (collision) {
            case 'Model path':
                def descriptor = checkout.resolve('schelm.yaml')
                Files.writeString(descriptor, Files.readString(descriptor).replace('models/application.', 'schemas/test/deployments/acme-order/application.'))
                break
            case 'staging Model path':
            case 'backup Model path':
                String sibling = collision.startsWith('staging')
                        ? 'schemas/test/deployments/.acme-order.schelm-staging' : 'schemas/test/deployments/.acme-order.schelm-backup'
                Files.createDirectories(checkout.resolve(sibling))
                Files.writeString(checkout.resolve(sibling + '/model.yaml'), 'authored')
                Path descriptor = checkout.resolve('schelm.yaml')
                Files.writeString(descriptor, Files.readString(descriptor).replaceAll('application: models/.*', 'application: ' + sibling + '/model.yaml'))
                break
            case 'retained backup':
                Files.createDirectories(schemaOutput().resolveSibling('.acme-order.schelm-backup'))
                Files.writeString(schemaOutput().resolveSibling('.acme-order.schelm-backup').resolve('retained.txt'), 'retained prior output')
                break
            case 'checkout alias':
                Files.createSymbolicLink(checkout.resolve('schemas'), checkout)
                break
            case 'cache alias':
                Files.createSymbolicLink(checkout.resolve('schemas'), checkout.resolve('.schelm'))
                break
            case 'symlink':
                Files.createSymbolicLink(checkout.resolve('schemas'), checkout.resolve('models'))
                break
        }
        def before = digests(checkout)

        when:
        def result = command('schemas')

        then:
        result.status == (collision == 'retained backup' ? 11 : 3)
        result.out.empty
        result.err.contains('[OUTPUT_')
        digests(checkout) == before

        where:
        collision << ['Model path', 'staging Model path', 'backup Model path', 'symlink', 'checkout alias', 'cache alias', 'retained backup']
    }
}
