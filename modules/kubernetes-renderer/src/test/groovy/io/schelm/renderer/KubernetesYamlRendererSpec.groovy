// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import io.schelm.targets.yaml.KubernetesOwnership
import io.schelm.renderexec.ContributionContent
import spock.lang.Specification
import spock.lang.TempDir
import groovy.json.JsonOutput
import java.util.concurrent.TimeUnit
import org.yaml.snakeyaml.Yaml

class KubernetesYamlRendererSpec extends Specification {
    @TempDir File decoderDirectory

    private boolean kubernetesDecode(String text, Map entries) {
        File schema = new File(decoderDirectory, 'contract.json')
        schema.setText(JsonOutput.toJson([type: 'object', required: ['data'], properties: [data: [
            type: 'object', required: entries.keySet().toList(), additionalProperties: false,
            properties: entries.collectEntries { key, value -> [(key): [type: 'string', enum: [value]]] }
        ]]]), 'UTF-8')
        File resource = new File(decoderDirectory, 'resource.yaml')
        resource.setText(text, 'UTF-8')
        File report = new File(decoderDirectory, 'report.json')
        def process = new ProcessBuilder('kubeconform', '-output', 'json', '-schema-location', schema.toURI().toString(), resource.absolutePath)
            .redirectErrorStream(true).redirectOutput(report).start()
        try {
            assert process.waitFor(30, TimeUnit.SECONDS): 'Kubernetes decoder validation timed out'
            assert process.exitValue() == 0: report.getText('UTF-8')
            true
        } finally {
            if (process.alive) process.destroyForcibly()
        }
    }

    // The GString key is the input that exercises normalization to a String key.
    @SuppressWarnings("groovydre:S8320")
    def 'class renderer treats GString values and keys as text and expands shared subtrees'() {
        given:
        String suffix = 'sample'
        Map shared = [app: suffix]
        List repeated = ["hello ${suffix}\n"]
        Map document = [apiVersion: 'v1', kind: 'ConfigMap', metadata: [name: suffix, labels: shared],
                        data: [("config-${suffix}"): "hello ${suffix}\n"],
                        spec: [labels: shared, first: repeated, second: repeated]]
        KubernetesResource resource = [asDocument: { -> document }] as KubernetesResource

        when:
        String emitted = KubernetesYamlRenderer.render(resource)
        def decoded = new Yaml().load(emitted)

        then:
        decoded.data == ['config-sample': 'hello sample\n']
        kubernetesDecode(emitted, ['config-sample': 'hello sample\n'])
        decoded.spec == [labels: [app: 'sample'], first: ['hello sample\n'], second: ['hello sample\n']]
        !emitted.contains('!!')
        !emitted.contains('&id')
        !emitted.contains('*id')
        emitted.contains('config-sample: |\n')
    }

    def 'cyclic class renderer data fails rather than generating aliases'() {
        given:
        Map cycle = [:]
        cycle.self = cycle
        KubernetesResource resource = [asDocument: { -> cycle }] as KubernetesResource

        when:
        KubernetesYamlRenderer.render(resource)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('Cyclic deployment data')
    }

    def 'standalone class renderer retains literal block values and document boundaries'() {
        given:
        Map entries = ['application.yaml': 'server:\n  port: 8080', notes: 'one\ntwo\n', last: 'end\n\n\n']
        def resources = ['first', 'second'].collect { name ->
            [asDocument: { -> [apiVersion: 'v1', kind: 'ConfigMap', metadata: [name: name], data: entries] }] as KubernetesResource
        }
        def processor = new KubernetesOwnership(new KubernetesOwnership.Context('class-test', 'fixture', '1', 'test'))

        when:
        String single = KubernetesYamlRenderer.render(resources.first())
        String stream = KubernetesYamlRenderer.renderAll(resources)
        String processed = processor.process(new ContributionContent(stream, 'application/yaml'), null).content()

        then:
        [single, stream, processed].each { text ->
            assert text.contains('application.yaml: |-\n')
            assert text.contains('notes: |\n')
            assert text.contains('last: |+\n')
            assert new Yaml().loadAll(text).every { it.data == entries }
            assert kubernetesDecode(text, entries)
        }
        new Yaml().loadAll(stream).collect { it.metadata.name } == ['first', 'second']
        new Yaml().loadAll(processed).collect { it.metadata.name } == ['first', 'second']
        KubernetesYamlRenderer.renderAll([]) == ''
    }
}
