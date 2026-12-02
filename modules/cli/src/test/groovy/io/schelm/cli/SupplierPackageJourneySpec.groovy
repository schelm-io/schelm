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

    Path checkout(String application) {
        Path source = Path.of(System.getProperty('schelm.cli.fixtures'), application)
        Path target = Files.createDirectory(temporary.resolve(application))
        Files.copy(source.resolve('schelm.yaml'), target.resolve('schelm.yaml'))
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
            def schema = new JsonSlurper().parse(checkout.resolve('schemas/io.schelm.supplier.SupplierEnvironments.schema.json').toFile())
            assert schema.'$defs'.values().any { it.get('properties')?.containsKey('platform') }
            assert schema.'$defs'.values().any { it.get('properties')?.containsKey('applicationTopicNaming') }
            new ZipFile(checkout.resolve("packages/$application-package-0.1.0-SNAPSHOT.zip").toFile()).withCloseable { product ->
                def descriptor = new YamlSlurper().parseText(product.getInputStream(product.getEntry('package.yaml')).getText('UTF-8'))
                assert descriptor.renderer.script != null
                assert !descriptor.renderer.containsKey('jar')
                assert !descriptor.targets.containsKey('scopes')
                String prep = application == 'sync-service' ? 'main.render.groovy' : 'prepare-neutral.render.groovy'
                def consumers = ['10-neutral.render.groovy', '2-kafka.render.groovy', '20-options.render.groovy']
                assert descriptor.scripts.entries == [prep] + consumers
                assert !product.getEntry('render/' + (application == 'sync-service' ? 'prepare-neutral.render.groovy' : 'main.render.groovy'))
                selected[application] = (consumers + descriptor.scripts.helpers).collectEntries { name ->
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
                assert projectionOwners == ['lib/schelm-reference-supplier-0.1.0-SNAPSHOT.jar']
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

    def 'the same completed neutral Models render from ordinary typed Groovy inputs'() {
        given:
        Path checkout = resolvedSyncCheckout()
        def yaml = invoke(checkout, 'render', ['--environment', 'test'])
        assert yaml.status == 0 : yaml.err
        Files.writeString(checkout.resolve('models/environment.groovy'), '''environment('test') {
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
}''')
        Files.writeString(checkout.resolve('models/application.groovy'), "version '1'\nconfig MESSAGE: 'neutral'\n")
        Files.writeString(checkout.resolve('schelm.yaml'), Files.readString(checkout.resolve('schelm.yaml'))
            .replace('models/environment.yaml', 'models/environment.groovy')
            .replace('models/application.yaml', 'models/application.groovy'))

        when:
        def groovy = invoke(checkout, 'render', ['--environment', 'test'])

        then:
        groovy.status == 0
        groovy.out == yaml.out
    }

    def 'Adhoc Supplier projections explicitly disable Kafka or fail for unresolved enabled requirements'() {
        given:
        Path checkout = resolvedSyncCheckout()
        Path inputs = Files.createDirectory(checkout.resolve('inputs'))
        new ZipFile(checkout.resolve('packages/sync-service-package-0.1.0-SNAPSHOT.zip').toFile()).withCloseable { archive ->
            archive.entries().toList().findAll { !it.directory && it.name.startsWith('render/') }.each { entry ->
                Files.write(inputs.resolve(entry.name.substring('render/'.length())), archive.getInputStream(entry).bytes)
            }
        }
        // The override deliberately selects the combined Adhoc recipe.
        Files.writeString(inputs.resolve('main.render.groovy'), '')
        Files.writeString(inputs.resolve('2-kafka.render.groovy'), '')
        Files.writeString(inputs.resolve('10-neutral.render.groovy'),
            "import supplier.render.SupplierRender\nSupplierRender.render(this, [configMapName:'adhoc', configEntries:[:], $flag])\n")
        Files.writeString(checkout.resolve('schelm.yaml'), Files.readString(checkout.resolve('schelm.yaml')) + '  inputs: inputs\n')

        when:
        def result = invoke(checkout, 'render', ['--environment', 'test'])

        then:
        result.status == status
        if (status == 0) assert documents(result.out)*.kind == ['ConfigMap']
        else {
            assert result.out.empty
            assert result.err.contains('phase=SCRIPT')
        }

        where:
        flag | status
        'kafkaEnabled:false' | 0
        'kafkaEnabled:true' | 9
        '' | 9
    }

    def 'a caught late shared-value error preserves the previous packaged CLI output'() {
        given:
        Path checkout = resolvedSyncCheckout()
        Path output = seedSyncOutput(checkout)
        Path bundle = output.resolve('application.yaml')
        byte[] previous = Files.readAllBytes(bundle)
        Path inputs = Files.createDirectory(checkout.resolve('inputs'))
        new ZipFile(checkout.resolve('packages/sync-service-package-0.1.0-SNAPSHOT.zip').toFile()).withCloseable { archive ->
            archive.entries().toList().findAll { !it.directory && it.name.startsWith('render/') }.each { entry ->
                Files.write(inputs.resolve(entry.name.substring('render/'.length())), archive.getInputStream(entry).bytes)
            }
        }
        Path late = inputs.resolve('20-options.render.groovy')
        Files.writeString(late, Files.readString(late) + '''
try {
    this.shared.require(new io.schelm.renderexec.RunKey('sync-service/missing', String))
} catch (io.schelm.renderexec.RenderExecutionException ignored) {
    // An authored catch cannot accept the contributions already produced by previous entries.
}
''')
        Files.writeString(checkout.resolve('schelm.yaml'), Files.readString(checkout.resolve('schelm.yaml')) + '  inputs: inputs\n')

        when:
        def result = invoke(checkout, 'render', ['--environment', 'test', '--output', output.toString()])

        then:
        result.status == 9
        result.out.empty
        result.err.contains('phase=SHARED; source role=render inputs; entry=3')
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
        values.environments.test.remove('messaging')
        Files.writeString(input, yaml(values))

        when:
        def result = invoke(checkout, 'render', ['--environment', 'test', '--output', output.toString()])

        then:
        result.status == 5
        result.out.empty
        result.err.contains('APPLICATION_MODEL')
        Files.readAllBytes(output.resolve('application.yaml')) == previous
    }

    def 'a counterfeit typed definition owner is rejected by real product preflight before Models'() {
        given:
        Path checkout = checkout('sync-service')
        Path product = checkout.resolve('packages/sync-service-package-0.1.0-SNAPSHOT.zip')
        Map<String, byte[]> entries = [:]
        new ZipFile(product.toFile()).withCloseable { archive ->
            archive.entries().toList().findAll { !it.directory }.each { entry -> entries[entry.name] = archive.getInputStream(entry).bytes }
        }
        Map descriptor = new YamlSlurper().parseText(new String(entries['package.yaml'], 'UTF-8'))
        descriptor.roots.environments.jar = descriptor.targets.jar
        entries['package.yaml'] = yaml(descriptor).getBytes('UTF-8')
        new ZipOutputStream(Files.newOutputStream(product)).withCloseable { zip ->
            entries.each { name, bytes -> zip.putNextEntry(new ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
        }
        Files.writeString(checkout.resolve('models/environment.yaml'), "throw new AssertionError('MODEL_EVALUATED')")

        when:
        io.schelm.distribution.ProductArchive.validate(product)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('environmentsType')
        failure.message.contains('environmentsJar')

        when:
        def result = invoke(checkout, 'resolve')

        then:
        result.status == 6
        result.out.empty
        !result.err.contains('MODEL_EVALUATED')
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
            assert result.err.contains('entry=3')
            assert Files.readAllBytes(output.resolve('application.yaml')) == previous
        }

        where:
        mode | model | status | kinds
        'disabled without values' | '\noptionalOutput: {enabled: false}\n' | 0 | ['ConfigMap', 'KafkaTopic', 'KafkaUser']
        'enabled with values' | '\noptionalOutput: {enabled: true, value: extra}\n' | 0 | ['ConfigMap', 'KafkaTopic', 'KafkaUser', 'ConfigMap']
        'enabled missing values' | '\noptionalOutput: {enabled: true}\n' | 9 | []
    }
}
