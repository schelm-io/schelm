// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import groovy.yaml.YamlSlurper
import groovy.json.JsonSlurper
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import groovy.yaml.YamlBuilder
import java.util.jar.JarInputStream

/** Actual finished products and executable CLI; no substitute renderer or Environment interpreter. */
class SupplierPackageJourneySpec extends Specification {
    @TempDir Path temporary
    @Shared private final PreviousPublication completeSyncOutput = new PreviousPublication()

    private static String referenceSupplierJar() {
        "schelm-reference-supplier-${System.getProperty('schelm.cli.version')}.jar"
    }

    Path checkout(String application) {
        Path source = Path.of(System.getProperty('schelm.cli.fixtures'), application)
        Path target = Files.createDirectory(temporary.resolve(application))
        ResolvedFixture.copyConfig(source, target)
        ['models', 'packages'].each { name -> ResolvedFixture.copyTree(source.resolve(name), target.resolve(name)) }
        target
    }

    Path resolvedSyncCheckout() {
        Path target = checkout('sync-service')
        ResolvedFixture.copyState(Path.of(System.getProperty('schelm.cli.fixtures'), 'sync-service'), target)
        target
    }

    Path seedSyncOutput(Path checkout) {
        Path output = checkout.resolve('output')
        completeSyncOutput.prepare(output.resolve('application.yaml')) {
            def first = invoke(checkout, 'render', ['--environment', 'test', '--output', output.toString()])
            assert first.status == 0 : first.err
            assert first.out.empty
        }
        output
    }

    Map invoke(Path checkout, String verb, List<String> arguments = []) {
        Path out = temporary.resolve('stdout'), err = temporary.resolve('stderr')
        def process = new ProcessBuilder([System.getProperty('schelm.cli.java'), '-XX:TieredStopAtLevel=1',
            '-jar', System.getProperty('schelm.cli.jar'), verb, checkout.toString()] + arguments)
            .directory(temporary.toFile()).redirectOutput(out.toFile()).redirectError(err.toFile()).start()
        process.outputStream.close()
        assert process.waitFor(60, TimeUnit.SECONDS)
        [status: process.exitValue(), out: Files.readString(out), err: Files.readString(err)]
    }
    void resolve(Path checkout) { def result = invoke(checkout, 'resolve'); assert result.status == 0 : result.err }
    static String yaml(Map values) {
        def output = new YamlBuilder()
        output.call(values)
        output.toString()
    }
    static List documents(String yaml) {
        yaml.split('(?m)^---$').findAll { !it.isBlank() }.collect { new YamlSlurper().parseText(it) }
    }

    def 'two neutral Applications select different preparation and identical Supplier output entries'() {
        given:
        Map selected = [:]

        expect:
        ['sync-service', 'api-service'].every { application ->
            Path checkout = checkout(application)
            resolve(checkout)
            def rendered = invoke(checkout, 'render', ['--environment', 'test'])
            assert rendered.status == 0 : rendered.err
            String expected = getClass().getResource("/supplier-output/${application}.yaml").getText('UTF-8')
            assert rendered.out == expected
            def resources = documents(rendered.out)
            assert resources*.kind == ['ConfigMap', 'KafkaTopic', 'KafkaUser']
            assert resources[0].data.PLATFORM_ZONE == 'west'
            assert resources[0].data.DEAD_LETTER_TOPIC == (application == 'sync-service' ? 'sync.DLT' : 'api.DLT')
            assert resources[1].spec.topicName == resources[0].data.DEAD_LETTER_TOPIC
            assert !Files.readString(checkout.resolve('schelm.yaml')).contains('overrides:')
            def schemas = invoke(checkout, 'schemas')
            assert schemas.status == 0 : schemas.err
            Path schemaFile = checkout.resolve("schemas/test/deployments/neutral-${application}")
                .resolve('io.schelm.ops.OpsEnvironment.builder-body.schema.json')
            def schema = new JsonSlurper().parse(schemaFile.toFile())
            assert schema.'$defs'.values().any { it.get('properties')?.containsKey('platform') }
            assert schema.'$defs'.values().any { it.get('properties')?.containsKey('applicationTopicNaming') }
            new ZipFile(checkout.resolve("packages/$application-package-0.1.0-SNAPSHOT.zip").toFile()).withCloseable { product ->
                def descriptor = new YamlSlurper().parseText(product.getInputStream(product.getEntry('package.yaml')).getText('UTF-8'))
                assert descriptor.renderer.script != null
                assert !descriptor.renderer.containsKey('jar')
                assert !descriptor.targets[0].containsKey('scopes')
                String prep = application == 'sync-service' ? 'main.render.groovy' : 'prepare-neutral.render.groovy'
                def kafkaPreparation = ['provide-kafka-topics.render.groovy',
                                        'prepare-kafka-user.render.groovy']
                def consumers = ['10-neutral.render.groovy', '2-kafka.render.groovy', '3-kafka-user.render.groovy',
                                 '20-options.render.groovy']
                assert descriptor.scripts.entries == kafkaPreparation + prep + consumers
                assert !product.getEntry('render/' + (application == 'sync-service' ? 'prepare-neutral.render.groovy' : 'main.render.groovy'))
                selected[application] = (kafkaPreparation + consumers + descriptor.scripts.helpers).collectEntries { name ->
                    [(name): product.getInputStream(product.getEntry('render/' + name)).getText('UTF-8')]
                }
                def projectionOwners = []
                product.entries().toList().findAll { it.name.endsWith('.jar') }.each { member ->
                    new JarInputStream(product.getInputStream(member)).withCloseable { jar ->
                        for (def entry = jar.nextJarEntry; entry != null; entry = jar.nextJarEntry) {
                            assert !entry.name.endsWith('PackageRenderer.class') && !entry.name.endsWith('RenderJourney.class')
                            if (entry.name == 'io/schelm/supplier/NeutralRenderValues.class')
                                projectionOwners << member.name
                        }
                    }
                }
                assert projectionOwners == ["lib/${referenceSupplierJar()}".toString()]
                assert !descriptor.jars.any { it.contains('/runtime-') }
            }
            Path output = checkout.resolve('output')
            def directory = invoke(checkout, 'render', ['--environment', 'test', '--output', output.toString()])
            assert directory.status == 0 : directory.err
            String bundle = application == 'api-service' ? 'manifests/resources.yml' : 'application.yaml'
            assert Files.readString(output.resolve(bundle)) == rendered.out
            true
        }
        selected['sync-service'] == selected['api-service']
    }

    def 'grouping alone preserves completed neutral YAML and Groovy output and configHash'() {
        given:
        Path checkout = resolvedSyncCheckout()
        Path inputs = copyRenderInputs(checkout)
        Path consumer = inputs.resolve('10-neutral.render.groovy')
        Files.writeString(consumer, Files.readString(consumer) + '''
new File(System.getProperty('user.dir'), 'config-hash').text = config.configHash
''')
        Path hash = temporary.resolve('config-hash')
        def yaml = invoke(checkout, 'render', ['--environment', 'test'])
        assert yaml.status == 0 : yaml.err
        String originalHash = Files.readString(hash)
        assert originalHash ==~ /[0-9a-f]{64}/
        Path catalog = checkout.resolve('schelm-repo.yaml')
        String original = Files.readString(catalog)
        String grouped = '''stages: {test: {production: false}}
operationsProjects:
  default: {project: ops.schelm.yaml}
deployments:
  neutral-sync-service: {descriptor: schelm.yaml, operationsContext: default, scope: sync}
scopes:
  sync: {parent: fulfillment}
  fulfillment: {}
'''
        Files.writeString(catalog, grouped)
        Files.delete(hash)
        def groupedYaml = invoke(checkout, 'render', ['--environment', 'test'])
        assert groupedYaml.status == 0 : groupedYaml.err
        assert groupedYaml.out == yaml.out
        assert Files.readString(hash) == originalHash

        and:
        Files.writeString(checkout.resolve('models/environment.groovy'), '''
    platform { zone 'west' }
    messaging {
        bootstrapServers 'kafka.neutral.svc:9093'
        clusterName 'neutral'
        topicReplicas 1
        applicationTopicNaming(['sync-service': [deadLetter: 'sync.DLT'], 'api-service': [deadLetter: 'api.DLT']])
        userNaming '{application}-{environment}-kafka'
        consumerGroupNaming '{user}-cg'
        credentialManagement io.schelm.api.KafkaCredentialManagement.PLATFORM_GENERATED
    }
''')
        Files.writeString(checkout.resolve('models/application.groovy'), "version '1'\nconfig MESSAGE: 'neutral'\n")
        Path project = checkout.resolve('ops.schelm.yaml')
        Files.writeString(project, Files.readString(project).replace('models/environment.yaml', 'models/environment.groovy'))
        Path descriptor = checkout.resolve('schelm.yaml')
        Files.writeString(descriptor, Files.readString(descriptor).replace('models/application.yaml', 'models/application.groovy'))
        Files.writeString(catalog, original)

        when:
        Files.delete(hash)
        def groovy = invoke(checkout, 'render', ['--environment', 'test'])

        then:
        groovy.status == 0
        groovy.out == yaml.out
        Files.readString(hash) == originalHash

        when:
        Files.writeString(catalog, grouped)
        Files.delete(hash)
        def groupedGroovy = invoke(checkout, 'render', ['--environment', 'test'])

        then:
        groupedGroovy.status == 0
        groupedGroovy.out == groovy.out
        Files.readString(hash) == originalHash
    }

    def 'selected Topic provider #provider exercises the exact Supplier interface contract'() {
        given:
        Path checkout = resolvedSyncCheckout()
        Path inputs = copyRenderInputs(checkout)
        Path entry = inputs.resolve('provide-kafka-topics.render.groovy')
        def source = getClass().getResource('/supplier-projection/handwritten-topics.render.groovy').getText('UTF-8')
        String replacement = switch (provider) {
            case 'handwritten' -> source
            case 'empty' -> source.replace('new LocalTopics(rows)', 'new LocalTopics([])')
            case 'wrong Class' -> source.replace(", type = KafkaTopics", "")
            default -> ''
        }
        Files.writeString(entry, replacement)

        when:
        def result = invoke(checkout, 'render', ['--environment', 'test', '--stacktrace'])

        then:
        result.status == status
        if (status == 0) {
            assert documents(result.out)*.kind == kinds
            if (provider == 'handwritten') {
                assert result.out == getClass().getResource('/supplier-output/sync-service.yaml').getText('UTF-8')
            }
        } else {
            assert result.out.empty
            assert result.err.contains('phase=DECLARATION')
            assert result.err.contains(diagnostic)
        }

        where:
        provider      | status | kinds                                  | diagnostic
        'handwritten' | 0      | ['ConfigMap', 'KafkaTopic', 'KafkaUser'] | null
        'empty'       | 0      | ['ConfigMap', 'KafkaUser']               | null
        'wrong Class' | 9      | []                                       | 'different Class identity'
        'missing'     | 9      | []                                       | 'Missing declared provider'
    }

    def 'a checkout replaces only the Topic renderer while using the finished Supplier provider'() {
        given:
        Path checkout = resolvedSyncCheckout()
        Path inputs = copyRenderInputs(checkout)
        String provider = 'provide-kafka-topics.render.groovy'
        String supplierJar = referenceSupplierJar()
        Path product = checkout.resolve('packages/sync-service-package-0.1.0-SNAPSHOT.zip')
        new ZipFile(product.toFile()).withCloseable { archive ->
            def member = archive.getEntry("lib/$supplierJar")
            new JarInputStream(archive.getInputStream(member)).withCloseable { supplier ->
                String source = "META-INF/schelm/supplier/$provider"
                def entry = supplier.nextJarEntry
                while (entry != null && entry.name != source) {
                    entry = supplier.nextJarEntry
                }
                assert entry != null
                assert supplier.readAllBytes() == Files.readAllBytes(inputs.resolve(provider))
            }
        }
        def replacement = getClass().getResource('/supplier-projection/local-topics.render.groovy')
        Files.writeString(inputs.resolve('2-kafka.render.groovy'), replacement.getText('UTF-8').replace('REFERENCE_SUPPLIER_JAR', supplierJar))
        def expected = documents(getClass().getResource('/supplier-output/sync-service.yaml').getText('UTF-8'))
        expected.find { it.kind == 'KafkaTopic' }.metadata.annotations['example.io/topic-renderer'] = 'checkout'

        when:
        def result = invoke(checkout, 'render', ['--environment', 'test'])

        then:
        assert result.status == 0 : result.err
        documents(result.out) == expected
    }

    def 'User preparation fails before duplicate application configuration'() {
        given:
        Path checkout = resolvedSyncCheckout()
        Path application = checkout.resolve('models/application.yaml')
        Map config = new YamlSlurper().parse(application.toFile()) as Map
        config.config.PLATFORM_ZONE = 'duplicate'
        Files.writeString(application, yaml(config))
        Path environment = checkout.resolve('models/environment.yaml')
        Map platform = new YamlSlurper().parse(environment.toFile()) as Map
        platform.kafkaDeployments = ['sync-service': [userName: 'INVALID']]
        Files.writeString(environment, yaml(platform))

        when:
        def result = invoke(checkout, 'render', ['--environment', 'test', '--stacktrace'])

        then:
        result.status == 5
        result.out.empty
        result.err.contains('APP_OP_PREPARATION')
        result.err.contains('explicit Kafka user name must be a valid Kubernetes resource name')
        !result.err.contains('Duplicate neutral configuration setting')
    }

    private Path copyRenderInputs(Path checkout) {
        Path inputs = Files.createDirectory(checkout.resolve('inputs'))
        new ZipFile(checkout.resolve('packages/sync-service-package-0.1.0-SNAPSHOT.zip').toFile()).withCloseable { archive ->
            archive.entries().toList().findAll { !it.directory && it.name.startsWith('render/') }.each { entry ->
                Files.write(inputs.resolve(entry.name.substring('render/'.length())), archive.getInputStream(entry).bytes)
            }
        }
        Files.writeString(checkout.resolve('schelm.yaml'), Files.readString(checkout.resolve('schelm.yaml')) + '  inputs: inputs\n')
        inputs
    }

    def 'a late null provided value preserves the previous packaged CLI output'() {
        given:
        Path checkout = resolvedSyncCheckout()
        Path output = seedSyncOutput(checkout)
        Path bundle = output.resolve('application.yaml')
        byte[] previous = Files.readAllBytes(bundle)
        Path inputs = copyRenderInputs(checkout)
        Path late = inputs.resolve('20-options.render.groovy')
        Files.writeString(late, Files.readString(late) + '''
@io.schelm.binding.Provides('sync-service/invalid') String invalid = null
''')

        when:
        def result = invoke(checkout, 'render', ['--environment', 'test', '--output', output.toString()])

        then:
        result.status == 9
        result.out.empty
        result.err.contains('phase=SHARED; source role=render inputs; entry=6')
        Files.readAllBytes(bundle) == previous
        output.toFile().list().toList() == ['application.yaml']
    }

    def 'enabled Supplier Kafka with missing Facts fails without replacing complete output'() {
        given:
        Path checkout = resolvedSyncCheckout()
        Path output = seedSyncOutput(checkout)
        byte[] previous = Files.readAllBytes(output.resolve('application.yaml'))
        Path input = checkout.resolve('models/environment.yaml')
        Map values = new YamlSlurper().parseText(Files.readString(input))
        values.remove('messaging')
        Files.writeString(input, yaml(values))

        when:
        def result = invoke(checkout, 'render', ['--environment', 'test', '--output', output.toString()])

        then:
        result.status == 5
        result.out.empty
        result.err.contains('APP_OP_PREPARATION')
        Files.readAllBytes(output.resolve('application.yaml')) == previous
    }

    def 'a selected marker-only renderer cannot bypass required Supplier binding'() {
        given:
        Path checkout = checkout('sync-service')
        Path product = checkout.resolve('packages/sync-service-package-0.1.0-SNAPSHOT.zip')
        Map<String, byte[]> entries = [:]
        new ZipFile(product.toFile()).withCloseable { archive ->
            archive.entries().toList().findAll { !it.directory }.each { entry ->
                entries[entry.name] = archive.getInputStream(entry).bytes
            }
        }
        Map descriptor = new YamlSlurper().parseText(new String(entries['package.yaml'], 'UTF-8'))
        descriptor.scripts.entries = ['marker.render.groovy']
        descriptor.scripts.helpers = []
        entries.keySet().removeIf { it.startsWith('render/') }
        entries['render/marker.render.groovy'] = '''
import io.schelm.manifests.kubernetes.configuration.ConfigMap
new File(System.getProperty('user.dir'), 'supplier-marker').text = 'ran'
render(ConfigMap) {
    metadata { name 'marker' }
    data([ready: 'true'])
}
'''.getBytes('UTF-8')
        entries['package.yaml'] = yaml(descriptor).getBytes('UTF-8')
        new ZipOutputStream(Files.newOutputStream(product)).withCloseable { zip ->
            entries.each { name, bytes -> zip.putNextEntry(new ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
        }
        resolve(checkout)
        Path marker = temporary.resolve('supplier-marker')
        def valid = invoke(checkout, 'render', ['--environment', 'test'])
        assert valid.status == 0 : valid.err
        assert Files.readString(marker) == 'ran'
        Files.delete(marker)
        Path model = checkout.resolve('models/environment.yaml')
        Map input = new YamlSlurper().parseText(Files.readString(model))
        if (problem == 'missing Fact') {
            input.remove('messaging')
        } else if (problem == 'invalid credentials') {
            input.messaging.credentialManagement = 'OPERATOR_PROVIDED'
        } else {
            Files.writeString(checkout.resolve('assignments.yaml'), 'roles: {unknown.role: messaging}\n')
            def id = new YamlSlurper().parse(checkout.resolve('schelm.yaml').toFile()).deploymentId
            Files.writeString(checkout.resolve('schelm-repo.yaml'), yaml([
                deployments: [(id): [descriptor: 'schelm.yaml', operationsContext: 'default',
                                     assignments: [test: 'assignments.yaml']]],
                operationsProjects: [default: [project: 'ops.schelm.yaml']],
                stages: [test: [production: false]]
            ]))
        }
        Files.writeString(model, yaml(input))

        when:
        def rejected = invoke(checkout, 'render', ['--environment', 'test'])

        then:
        rejected.status == 5
        rejected.err.contains('APP_OP_PREPARATION')
        if (reason != null) assert rejected.err.contains(reason)
        rejected.out.empty
        !Files.exists(marker)

        where:
        problem               | reason
        'missing Fact'        | 'Fact selection MISSING'
        'invalid credentials' | null
        'unknown role'        | 'Fact selection UNKNOWN_ROLE'
    }

    def 'a counterfeit #typeRole owner is rejected by real product preflight before Models'() {
        given:
        Path checkout = checkout('sync-service')
        Path product = checkout.resolve('packages/sync-service-package-0.1.0-SNAPSHOT.zip')
        Map<String, byte[]> entries = [:]
        new ZipFile(product.toFile()).withCloseable { archive ->
            archive.entries().toList().findAll { !it.directory }.each { entry -> entries[entry.name] = archive.getInputStream(entry).bytes }
        }
        Map descriptor = new YamlSlurper().parseText(new String(entries['package.yaml'], 'UTF-8'))
        if (typeRole == 'preparerType') descriptor.preparation.jar = descriptor.targets[0].jar
        else descriptor.roots.application.jar = descriptor.targets[0].jar
        entries['package.yaml'] = yaml(descriptor).getBytes('UTF-8')
        new ZipOutputStream(Files.newOutputStream(product)).withCloseable { zip ->
            entries.each { name, bytes -> zip.putNextEntry(new ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
        }
        Files.writeString(checkout.resolve('models/environment.yaml'), "throw new AssertionError('MODEL_EVALUATED')")

        when:
        io.schelm.distribution.ProductArchive.validate(product)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains(typeRole)
        failure.message.contains(ownerRole)

        when:
        def result = invoke(checkout, 'resolve')

        then:
        result.status == 6
        result.out.empty
        !result.err.contains('MODEL_EVALUATED')

        where:
        typeRole           | ownerRole
        'applicationType' | 'applicationJar'
        'preparerType'     | 'preparerJar'
    }

    def 'Supplier optional output #mode preserves prior complete publication on invalid later Script'() {
        given:
        Path checkout = resolvedSyncCheckout()
        Path output = seedSyncOutput(checkout)
        byte[] previous = Files.readAllBytes(output.resolve('application.yaml'))
        Files.writeString(checkout.resolve('models/application.yaml'), Files.readString(checkout.resolve('models/application.yaml')) + model)

        when:
        def result = invoke(checkout, 'render', ['--environment', 'test', '--output', output.toString()])

        then:
        result.status == status
        result.out.empty
        if (status == 0) {
            assert documents(Files.readString(output.resolve('application.yaml')))*.kind == kinds
        } else {
            assert result.err.contains('phase=SCRIPT')
            assert result.err.contains('entry=6')
            assert Files.readAllBytes(output.resolve('application.yaml')) == previous
        }

        where:
        mode | model | status | kinds
        'disabled without values' | '\noptionalOutput: {enabled: false}\n' | 0 | ['ConfigMap', 'KafkaTopic', 'KafkaUser']
        'enabled with values' | '\noptionalOutput: {enabled: true, value: extra}\n' | 0 | ['ConfigMap', 'KafkaTopic', 'KafkaUser', 'ConfigMap']
        'enabled missing values' | '\noptionalOutput: {enabled: true}\n' | 9 | []
    }
}
