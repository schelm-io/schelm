// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import org.yaml.snakeyaml.Yaml
import spock.lang.Specification

class YamlTreeSpec extends Specification {
    def 'an ordinary key is literal and a path key expands, in write order'() {
        when:
        Map tree = YamlTree.build {
            put 'argocd.argoproj.io/sync-wave', '-1'
            putPath 'spec.refresh.interval', '1h'
            nest('labels') { put 'app.kubernetes.io/name', 'sample' }
            nestPath('spec.target') { put 'name', 'sample' }
        }

        then:
        tree == ['argocd.argoproj.io/sync-wave': '-1', spec: [refresh: [interval: '1h'], target: [name: 'sample']],
                 labels: ['app.kubernetes.io/name': 'sample']]
        tree.keySet().toList() == ['argocd.argoproj.io/sync-wave', 'spec', 'labels']
    }

    def 'null omits, putNull writes a null, and false, zero and empty values are kept'() {
        when:
        Map tree = YamlTree.build {
            put 'omitted', null
            putPath 'also.omitted', null
            putNull 'literal.null'
            putNullPath 'path.null'
            put 'flag', false
            put 'count', 0
            put 'text', ''
            put 'list', []
            put 'map', [:]
            nest('empty') { put 'skipped', null }
        }

        then:
        tree == ['literal.null': null, path: [null: null], flag: false, count: 0, text: '', list: [], map: [:]]
        tree.containsKey('literal.null')
        !tree.containsKey('omitted')
        !tree.containsKey('empty')
    }

    def 'a second write names the path, and a literal key and a path key stay distinct'() {
        when:
        YamlTree.build { nest('metadata') { put 'a', 1; put 'a', 2 } }

        then:
        IllegalStateException twice = thrown()
        twice.message == "Key 'metadata.a' is written twice"

        when:
        Map tree = YamlTree.build { put 'x.y', 1; putPath 'x.y', 2 }

        then:
        tree == ['x.y': 1, x: [y: 2]]

        when:
        YamlTree.build { nest('annotations') { put 'a.b/c', 1; put 'a.b/c', 2 } }

        then:
        IllegalStateException e1 = thrown()
        e1.message == "Key 'annotations.\"a.b/c\"' is written twice"
    }

    def 'a value that is also a parent fails in either order'() {
        when:
        YamlTree.build { put 'spec', 'value'; putPath 'spec.name', 'x' }

        then:
        IllegalStateException e2 = thrown()
        e2.message == "Key 'spec' holds a value and is also a parent of 'spec.name'"

        when:
        YamlTree.build { putPath 'spec.name', 'x'; put 'spec', [:] }

        then:
        IllegalStateException e3 = thrown()
        e3.message == "Key 'spec' is written twice"

        when:
        YamlTree.build { put 'spec', [:]; nest('spec') { put 'name', 'x' } }

        then:
        IllegalStateException e4 = thrown()
        e4.message == "Key 'spec' holds a value and is also a parent of 'spec.name'"
    }

    def 'blank keys and blank path segments are rejected'() {
        when:
        YamlTree.build { put ' ', 1 }

        then:
        thrown(IllegalArgumentException)

        when:
        YamlTree.build { putPath 'a..b', 1 }

        then:
        IllegalArgumentException e5 = thrown()
        e5.message == "Path 'a..b' has a blank segment"
    }

    def 'changing a supplied Map or List after the build leaves the tree intact'() {
        given:
        Map labels = [app: 'sample']
        List items = [[key: 'one']]
        Map tree = YamlTree.build { put 'labels', labels; put 'items', items }

        when:
        labels.app = 'changed'
        labels.extra = 'x'
        items[0].key = 'changed'
        items << [key: 'two']

        then:
        tree == [labels: [app: 'sample'], items: [[key: 'one']]]
        !tree.labels.is(labels)
    }

    def 'a builder body can compute values from its caller and build list items'() {
        given:
        String name = 'sample'

        when:
        Map tree = YamlTree.build {
            put 'name', name
            put 'data', ['one', 'two'].collect { String id -> YamlTree.build { put 'secretKey', id; putPath 'remoteRef.key', "$name/$id" } }
        }

        then:
        tree == [name: 'sample', data: [[secretKey: 'one', remoteRef: [key: 'sample/one']], [secretKey: 'two', remoteRef: [key: 'sample/two']]]]
    }

    def 'a namespaced custom resource without a target class renders with the literal annotation key'() {
        given:
        Map document = YamlTree.build {
            put 'apiVersion', 'external-secrets.io/v1'
            put 'kind', 'ExternalSecret'
            nest('metadata') {
                put 'name', 'sample'
                put 'namespace', 'sample-namespace'
                nest('annotations') { put 'argocd.argoproj.io/sync-wave', '-1' }
            }
            nest('spec') {
                put 'refreshInterval', '1h'
                nest('secretStoreRef') { put 'kind', 'ClusterSecretStore'; put 'name', 'sample-store' }
                nest('target') { put 'name', 'sample-secret' }
                put 'data', [YamlTree.build { put 'secretKey', 'password'; putPath 'remoteRef.key', 'sample/password' }]
            }
        }
        KubernetesResource resource = [asDocument: { -> document }] as KubernetesResource

        when:
        String emitted = KubernetesYamlRenderer.render(resource)
        Map decoded = new Yaml().load(emitted)

        then:
        decoded == document
        emitted.contains('argocd.argoproj.io/sync-wave: "-1"')
        emitted.indexOf('apiVersion') < emitted.indexOf('kind') && emitted.indexOf('kind') < emitted.indexOf('metadata')
    }
}
