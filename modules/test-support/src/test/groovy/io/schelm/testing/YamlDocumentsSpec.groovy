// SPDX-License-Identifier: Apache-2.0
package io.schelm.testing

import io.schelm.artifact.*
import spock.lang.Specification

class YamlDocumentsSpec extends Specification {
    def 'selects exact artifact and parses ordered YAML stream including flow markers and scalar types'() {
        given:
        def artifact = new Artifact('nested/resources.yaml', 'application/yaml', '''--- {apiVersion: v1, kind: ConfigMap, metadata: {name: first}, data: {text: 'false', number: 0}}
...
---
apiVersion: v1
kind: ConfigMap
metadata: {name: second, namespace: explicit}
data:
  message: |-
    before
    ---
    after
''', [])
        def snapshot = new ArtifactSnapshot([new Artifact('unrelated.txt', 'text/plain', 'keep', []), artifact], [])
        when:
        def selected = YamlDocuments.artifact(snapshot, 'nested/resources.yaml')
        def documents = YamlDocuments.documents(selected)
        then:
        selected.is(artifact)
        documents*.metadata*.name == ['first', 'second']
        YamlDocuments.resource(documents, 'v1', 'ConfigMap', 'first').data == [text: 'false', number: 0]
        YamlDocuments.resource(documents, 'v1', 'ConfigMap', 'second', 'explicit').data.message == 'before\n---\nafter'
    }

    def 'rejects #problem artifact selection'() {
        when:
        YamlDocuments.artifact(new ArtifactSnapshot(artifacts, []), 'wanted.yaml')
        then:
        thrown(IllegalArgumentException)
        where:
        problem     | artifacts
        'missing'   | [new Artifact('other.yaml', 'application/yaml', '{}', [])]
        'ambiguous' | [new Artifact('wanted.yaml', 'application/yaml', '{}', []), new Artifact('wanted.yaml', 'application/yaml', '{}', [])]
        'non YAML'  | [new Artifact('wanted.yaml', 'text/plain', '{}', [])]
    }

    def 'direct structural parsing rejects unsupported artifact media types'() {
        when:
        YamlDocuments.documents(new Artifact('looks-like-yaml.txt', 'text/plain', 'name: valid-yaml', []))
        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('text/plain')
        failure.message.contains('looks-like-yaml.txt')
    }

    def 'does not flatten malformed duplicate-key or non-mapping documents'() {
        when:
        YamlDocuments.documents(new Artifact('test.yaml', 'application/yaml', text, []))
        then:
        thrown(RuntimeException)
        where:
        text << ['name: a\nname: b', '[one, two]', 'name: [unterminated']
    }
}
