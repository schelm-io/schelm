// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.yaml.YamlBuilder
import groovy.yaml.YamlSlurper
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir
import java.nio.file.*
import java.util.concurrent.TimeUnit
import java.util.zip.*

/** Declared catalog -> completed semantic Kafka -> ordinary Supplier projection -> complete publication. */
class DeclaredInputJourneySpec extends Specification {
    @Shared @TempDir Path fixture
    @Shared Path prepared
    @TempDir Path temporary

    void setupSpec() {
        prepared = fixture.resolve('prepared')
        ResolvedFixture.copyTree(Path.of(System.getProperty('schelm.cli.fixtures'), 'sync-service'), prepared)
        Map<String, byte[]> entries = archive(prepared.resolve('packages/sync-service-package-0.1.0-SNAPSHOT.zip'))
        Map descriptor = new YamlSlurper().parseText(new String(entries['package.yaml'], 'UTF-8'))
        String jar = 'lib/diagnostic-fixtures.jar'
        entries[jar] = Files.readAllBytes(Path.of(System.getProperty('schelm.cli.diagnosticFixtures')))
        descriptor.jars.add(jar)
        descriptor.roots = [application: root('CatalogApplication', jar)]
        descriptor.preparation.type = 'io.schelm.supplier.KafkaJointPreparer'
        descriptor.inputs = [topicCatalog: root('TopicCatalog', jar) + [required: true],
                             extraCatalog: root('TopicCatalog', jar) + [required: false]]
        String supplierHelper = descriptor.scripts.helpers.find { it == 'SupplierRender.groovy' }
        assert supplierHelper != null
        byte[] supplierText = entries['render/' + supplierHelper]
        def kafkaEntries = ['provide-kafka-topics.render.groovy',
                            'prepare-kafka-user.render.groovy', '2-kafka.render.groovy', '3-kafka-user.render.groovy']
        entries.keySet().removeIf { it.startsWith('render/') && it.substring(7) != supplierHelper && !(it.substring(7) in kafkaEntries) }
        descriptor.scripts.entries = kafkaEntries.take(2) + '10-catalog.render.groovy' + kafkaEntries.drop(2)
        descriptor.scripts.helpers = [supplierHelper]
        entries['render/' + supplierHelper] = supplierText
        entries['render/10-catalog.render.groovy'] = '''import io.schelm.binding.Requires
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.renderer.StrimziKafkaUser
import io.schelm.renderer.ConfigMapProjection
import supplier.render.SupplierRender

@Requires('standard-supplier/kafka-inputs') KafkaRenderInputs kafka
@Requires('standard-supplier/kafka-user') StrimziKafkaUser kafkaUser
SupplierRender.renderConfig(this, [configMapName:ConfigMapProjection.runtimeName(metadata.id), configEntries:kafka.names])
'''.getBytes('UTF-8')
        entries['package.yaml'] = yaml(descriptor).getBytes('UTF-8')
        writeArchive(prepared.resolve('packages/sync-service-package-0.1.0-SNAPSHOT.zip'), entries)
        Files.deleteIfExists(prepared.resolve('locks/test/deployments/neutral-sync-service.lock'))
        Files.writeString(prepared.resolve('models/environment.yaml'), '''messaging:
  bootstrapServers: kafka.neutral.svc:9093
  clusterName: neutral
  topicReplicas: 1
  templateTopicNaming: '{environment}-{application}-{topic}'
  userNaming: '{application}-{environment}-kafka'
  consumerGroupNaming: '{user}-cg'
  credentialManagement: PLATFORM_GENERATED
''')
        Files.writeString(prepared.resolve('models/application.yaml'), "version: '1'\n")
        Files.createDirectories(prepared.resolve('generated'))
        Files.writeString(prepared.resolve('generated/topics.json'), JsonOutput.toJson(catalog(3)))
        Files.writeString(prepared.resolve('schelm.yaml'), Files.readString(prepared.resolve('schelm.yaml'))
            .replace('  application: models/application.yaml', '  inputs: {topicCatalog: generated/topics.json}\n  application: models/application.yaml'))
        def resolved = invokeAt(fixture, ['resolve', prepared.toString(), '--write-lock'])
        assert resolved.status == 0 : resolved.err
    }

    def '240-entry JSON and YAML catalogs render equivalent expected resources, then replace additions and removals'() {
        given:
        Path checkout = copyCheckout()
        Path data = checkout.resolve('generated/topics.json')
        Files.writeString(data, JsonOutput.toJson(catalog(240)))
        Path output = temporary.resolve('output')
        byte[] lock = Files.readAllBytes(checkout.resolve('locks/test/deployments/neutral-sync-service.lock'))

        when:
        def first = render(checkout, output)
        then:
        assert first.status == 0 : first.err
        def jsonBytes = Files.readAllBytes(output.resolve('application.yaml'))
        def topics = documents(new String(jsonBytes, 'UTF-8')).findAll { it.kind == 'KafkaTopic' }
        topics.size() == 240
        topics*.spec*.topicName.toSet() == (1..240).collect { "test-sync-service-topic$it".toString() }.toSet()
        topics.every { it.spec.partitions == 3 }

        when:
        Files.writeString(checkout.resolve('generated/topics.yaml'), yaml(catalog(240)))
        Files.writeString(checkout.resolve('schelm.yaml'), Files.readString(checkout.resolve('schelm.yaml')).replace('topics.json', 'topics.yaml'))
        def second = render(checkout, output)
        then:
        assert second.status == 0 : second.err
        Files.readAllBytes(output.resolve('application.yaml')) == jsonBytes

        when:
        Files.writeString(checkout.resolve('generated/topics.yaml'), yaml([entries:[topic2:[partitions:5], added:[partitions:2], disabled:[partitions:1,enabled:false]]]))
        def changed = render(checkout, output)
        then:
        assert changed.status == 0 : changed.err
        def updated = documents(Files.readString(output.resolve('application.yaml'))).findAll { it.kind == 'KafkaTopic' }
        updated*.spec*.topicName.toSet() == (['test-sync-service-topic2','test-sync-service-added'] as Set)
        updated.find { it.spec.topicName.endsWith('topic2') }.spec.partitions == 5
        Files.readAllBytes(checkout.resolve('locks/test/deployments/neutral-sync-service.lock')) == lock

        when:
        Files.writeString(checkout.resolve('generated/topics.yaml'), 'entries: {}\n')
        def empty = render(checkout, output)
        then:
        assert empty.status == 0 : empty.err
        documents(Files.readString(output.resolve('application.yaml'))).findAll { it.kind == 'KafkaTopic' }.isEmpty()

        when:
        def schemas = invokeAt(temporary, ['schemas', checkout.toString()])
        then:
        assert schemas.status == 0 : schemas.err
        new JsonSlurper().parse(checkout.resolve('schemas/test/deployments/neutral-sync-service/example.checkoutinputs.TopicCatalog.schema.json').toFile()).'$defs'.values()
            .any { node -> node.get('properties')?.get('entries')?.get('additionalProperties') instanceof Map }
    }

    def 'four independent deployment directories share the Package and Environment with distinct output ownership'() {
        given:
        Path root = copyCheckout()
        def owners = []
        Map catalog = [deployments: [:], operationsProjects: [shared: [project: 'ops.schelm.yaml']],
                       stages: [test: [production: false]]]
        expect:
        ['north','south','east','west'].every { name ->
            Path deployment = root.resolve('deployments/' + name)
            Files.createDirectories(deployment)
            Files.writeString(root.resolve("generated/${name}.json"), JsonOutput.toJson([entries:[(name+'-events'):[partitions:3]]]))
            def descriptor = new YamlSlurper().parse(root.resolve('schelm.yaml').toFile()) as Map
            String id = 'neutral-' + name
            descriptor.deploymentId = id
            descriptor.render.defaultNamespace = 'neutral-' + name
            descriptor.models.inputs.topicCatalog = "generated/${name}.json".toString()
            Files.writeString(deployment.resolve('schelm.yaml'), yaml(descriptor))
            catalog.deployments[id] = [descriptor: "deployments/${name}/schelm.yaml".toString(), operationsContext: 'shared']
            Files.writeString(root.resolve('schelm-repo.yaml'), yaml(catalog))
            def resolved = invokeAt(temporary, ['resolve', '--checkout', root.toString(), '--deployment', id])
            assert resolved.status == 0 : resolved.err
            def result = invokeAt(temporary, ['render', '--checkout', root.toString(), '--deployment', id, '-s', 'test',
                '-o', deployment.resolve('rendered').toString()])
            assert result.status == 0 : result.err
            String output = Files.readString(deployment.resolve('rendered/application.yaml'))
            assert output.contains('neutral-' + name)
            owners << output
            true
        }
        owners.toSet().size() == 4
    }

    def 'invalid #problem fails before replacing a complete output'() {
        given:
        Path checkout = copyCheckout()
        Path output = temporary.resolve('complete')
        assert render(checkout, output).status == 0
        byte[] previous = Files.readAllBytes(output.resolve('application.yaml'))
        if (problem == 'unknown declaration') {
            Files.writeString(checkout.resolve('schelm.yaml'), Files.readString(checkout.resolve('schelm.yaml')).replace('topicCatalog:', 'unknownCatalog:'))
        } else Files.writeString(checkout.resolve('generated/topics.json'), text)

        when:
        def result = render(checkout, output)
        then:
        result.status != 0
        result.out.isEmpty()
        result.err.contains('DATA_INPUTS')
        if (problem != 'unknown declaration') {
            assert result.err.contains("declared input='topicCatalog'")
            assert result.err.contains('topics.json')
        }
        Files.readAllBytes(output.resolve('application.yaml')) == previous

        where:
        problem | text
        'duplicate key' | '{"entries":{},"entries":{}}'
        'unknown member' | '{"entries":{"topic":{"partitions":3,"surprise":true}}}'
        'invalid partitions' | '{"entries":{"topic":{"partitions":0}}}'
        'null member' | '{"entries":{"topic":{"partitions":null}}}'
        'unknown declaration' | ''
    }

    def 'required source on a non-required LINK is valid and remains separate from the required primary LINK'() {
        given:
        Path checkout = copyCheckout()
        changeProduct(checkout) { it.inputs.extraCatalog.required = true }
        Files.copy(checkout.resolve('generated/topics.json'), checkout.resolve('generated/extra.json'))
        Files.writeString(checkout.resolve('schelm.yaml'), Files.readString(checkout.resolve('schelm.yaml'))
            .replace('topicCatalog: generated/topics.json', 'topicCatalog: generated/topics.json, extraCatalog: generated/extra.json'))
        assert invokeAt(temporary, ['resolve', checkout.toString()]).status == 0
        when:
        def result = render(checkout, temporary.resolve('output'))
        then:
        assert result.status == 0 : result.err
    }

    def 'missing selected data file uses owned source-access status and preserves previous output'() {
        given:
        Path checkout = copyCheckout()
        Path output = temporary.resolve('complete')
        assert render(checkout, output).status == 0
        byte[] previous = Files.readAllBytes(output.resolve('application.yaml'))
        Files.delete(checkout.resolve('generated/topics.json'))
        when:
        def result = render(checkout, output)
        then:
        result.status == 4
        result.err.contains('DATA_INPUTS')
        result.err.contains("declared input='topicCatalog'")
        result.err.contains('topics.json')
        result.err.contains('missing or unreadable')
        Files.readAllBytes(output.resolve('application.yaml')) == previous
    }

    def 'default and quiet declared-input diagnostics expose owned facts for #problem quiet=#quiet'() {
        given:
        Path checkout = copyCheckout()
        Path descriptor = checkout.resolve('schelm.yaml')
        Path data = checkout.resolve('generated/topics.json')
        switch (problem) {
            case 'unknown':
                Files.writeString(descriptor, Files.readString(descriptor).replace('topicCatalog: generated/topics.json', 'unknownCatalog: generated/missing.json'))
                break
            case 'required':
                Files.writeString(descriptor, Files.readString(descriptor).replace('inputs: {topicCatalog: generated/topics.json}', 'inputs: {}'))
                break
            case 'format':
                Files.writeString(descriptor, Files.readString(descriptor).replace('topics.json','topics.toml'))
                break
            case 'access': Files.delete(data); break
            case 'syntax': Files.writeString(data, '{"ignored":"SECRET_VALUE","entries":{"events":{"partitions":]}}'); break
            case 'validation': Files.writeString(data, '{"entries":{"events":{"partitions":0}}}'); break
        }
        when:
        def result = invokeAt(temporary, ['render',checkout.toString(),'-s','test'] + (quiet ? ['-q'] : []))
        then:
        result.status == expectedStatus
        result.out.isEmpty()
        facts.every { result.err.contains(it) }
        !result.err.contains('Exception:')
        !result.err.contains('SECRET_VALUE')
        println "Declared input $problem quiet=$quiet:\n${result.err}"
        where:
        [problem, expectedStatus, facts, quiet] << [
            ['unknown',5,["declared input='unknownCatalog'",'unknown declaration',"allowed declarations=['extraCatalog', 'topicCatalog']"]],
            ['required',5,["declared input='topicCatalog'",'[not selected]','source selection is required']],
            ['format',5,['topics.toml','unsupported data format','.yaml, .yml, .json']],
            ['access',4,["declared input='topicCatalog'",'topics.json','missing or unreadable']],
            ['syntax',5,['topics.json',"pointer='/entries/events/partitions'",'line=1','column=']],
            ['validation',5,['TopicDeclaration','partitions','declared constraints']]
        ].collectMany { row -> [row+[false], row+[true]] }
    }

    def 'omitted required source fails before touching previous output'() {
        given:
        Path checkout = copyCheckout()
        Path output = temporary.resolve('complete')
        assert render(checkout, output).status == 0
        byte[] previous = Files.readAllBytes(output.resolve('application.yaml'))
        Files.writeString(checkout.resolve('schelm.yaml'), Files.readString(checkout.resolve('schelm.yaml'))
            .replace('inputs: {topicCatalog: generated/topics.json}', 'inputs: {}'))
        when:
        def result = render(checkout, output)
        then:
        result.status == 5
        result.err.contains("declared input='topicCatalog'")
        result.err.contains('[not selected]')
        Files.readAllBytes(output.resolve('application.yaml')) == previous
    }

    def 'trusted #problem is rejected before Application execution'() {
        given:
        Path checkout = copyCheckout()
        changeProduct(checkout, mutate)
        Path sentinel = temporary.resolve('application-executed')
        Files.writeString(checkout.resolve('models/application.groovy'), "new File('${sentinel}').text = 'executed'; version '1'")
        Files.writeString(checkout.resolve('schelm.yaml'), Files.readString(checkout.resolve('schelm.yaml')).replace('application.yaml','application.groovy'))
        assert invokeAt(temporary, ['resolve', checkout.toString()]).status == 0
        when:
        def result = render(checkout, temporary.resolve('output'))
        then:
        result.status == 6
        result.err.contains('PACKAGE_LOADING')
        !Files.exists(sentinel)
        where:
        problem | mutate
        'optional source on required LINK' | { it.inputs.topicCatalog.required=false }
        'owned relationship' | { it.roots.application.type='example.checkoutinputs.OwnedInputApplication' }
        'different LINK type' | { it.roots.application.type='example.checkoutinputs.WrongInputApplication' }
        'automatic default' | { it.roots.application.type='example.checkoutinputs.DefaultInputApplication' }
        'keyed input root' | { it.inputs.topicCatalog.type='example.checkoutinputs.KeyedCatalog'; it.inputs.topicCatalog.schemas=['example.checkoutinputs.KeyedCatalog.schema.json'] }
        'non-Schema type' | { it.inputs.topicCatalog.type='example.checkoutinputs.PlainData'; it.inputs.topicCatalog.schemas=['example.checkoutinputs.PlainData.schema.json'] }
    }

    def 'data classes must be in their exact declared defining JAR before Model loading'() {
        given:
        Path checkout = copyCheckout()
        changeProduct(checkout) { it.inputs.topicCatalog.jar=it.targets[0].jar }
        when:
        def result = invokeAt(temporary, ['resolve', checkout.toString()])
        then:
        result.status == 6
        !Files.exists(checkout.resolve('locks/test/deployments/neutral-sync-service.lock'))
    }

    private void changeProduct(Path checkout, Closure change) {
        Path product=checkout.resolve('packages/sync-service-package-0.1.0-SNAPSHOT.zip')
        Map contents=archive(product)
        Map descriptor=new YamlSlurper().parseText(new String(contents['package.yaml'],'UTF-8'))
        change(descriptor)
        contents['package.yaml']=yaml(descriptor).getBytes('UTF-8')
        writeArchive(product,contents)
        Files.delete(checkout.resolve('locks/test/deployments/neutral-sync-service.lock'))
    }

    private Path copyCheckout() { Path target = temporary.resolve('checkout'); ResolvedFixture.copyTree(prepared, target); target }
    private Map render(Path checkout, Path output) { invokeAt(temporary, ['render', checkout.toString(), '-s', 'test', '-o', output.toString()]) }
    private static Map root(String name, String jar) { [type:'example.checkoutinputs.'+name, jar:jar, schemas:['example.checkoutinputs.'+name+'.schema.json']] }
    private static Map catalog(int count) { [entries:(1..count).collectEntries { [('topic'+it):[partitions:3]] }] }
    private static String yaml(Map map) { def y = new YamlBuilder(); y.call(map); y.toString() }
    private static List documents(String text) { text.split('(?m)^---$').findAll { !it.isBlank() }.collect { new YamlSlurper().parseText(it) } }
    private static Map<String, byte[]> archive(Path path) {
        new ZipFile(path.toFile()).withCloseable { zip -> zip.entries().toList().findAll { !it.directory }.collectEntries { [(it.name):zip.getInputStream(it).bytes] } }
    }
    private static void writeArchive(Path path, Map<String, byte[]> entries) {
        new ZipOutputStream(Files.newOutputStream(path)).withCloseable { zip -> entries.each { name,bytes -> zip.putNextEntry(new ZipEntry(name)); zip.write(bytes); zip.closeEntry() } }
    }
    private static Map invokeAt(Path cwd, List<String> args) {
        Path out=Files.createTempFile(cwd,'stdout','.txt'), err=Files.createTempFile(cwd,'stderr','.txt')
        def process = new ProcessBuilder([System.getProperty('schelm.cli.java'),'-XX:TieredStopAtLevel=1','-jar',System.getProperty('schelm.cli.jar')]+args)
            .directory(cwd.toFile()).redirectOutput(out.toFile()).redirectError(err.toFile()).start()
        process.outputStream.close()
        assert process.waitFor(90,TimeUnit.SECONDS)
        [status:process.exitValue(),out:Files.readString(out),err:Files.readString(err)]
    }
}
