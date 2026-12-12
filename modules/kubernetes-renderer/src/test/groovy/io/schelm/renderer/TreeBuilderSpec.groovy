// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import io.schelm.targets.TreeBuilder
import org.yaml.snakeyaml.Yaml
import spock.lang.Specification

class TreeBuilderSpec extends Specification {
    def 'an ordinary key is literal and a path key expands, in write order'() {
        when:
        Map tree = TreeBuilder.build {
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
        Map tree = TreeBuilder.build {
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
        TreeBuilder.build { nest('metadata') { put 'a', 1; put 'a', 2 } }

        then:
        IllegalStateException twice = thrown()
        twice.message == "Key 'metadata.a' is written twice"

        when:
        Map tree = TreeBuilder.build { put 'x.y', 1; putPath 'x.y', 2 }

        then:
        tree == ['x.y': 1, x: [y: 2]]

        when:
        TreeBuilder.build { nest('annotations') { put 'a.b/c', 1; put 'a.b/c', 2 } }

        then:
        IllegalStateException e1 = thrown()
        e1.message == "Key 'annotations.\"a.b/c\"' is written twice"
    }

    def 'a value that is also a parent fails in either order'() {
        when:
        TreeBuilder.build { put 'spec', 'value'; putPath 'spec.name', 'x' }

        then:
        IllegalStateException e2 = thrown()
        e2.message == "Key 'spec' holds a value and is also a parent of 'spec.name'"

        when:
        TreeBuilder.build { putPath 'spec.name', 'x'; put 'spec', [:] }

        then:
        IllegalStateException e3 = thrown()
        e3.message == "Key 'spec' is written twice"

        when:
        TreeBuilder.build { put 'spec', [:]; nest('spec') { put 'name', 'x' } }

        then:
        IllegalStateException e4 = thrown()
        e4.message == "Key 'spec' holds a value and is also a parent of 'spec.name'"
    }

    def 'blank keys and blank path segments are rejected'() {
        when:
        TreeBuilder.build { put ' ', 1 }

        then:
        thrown(IllegalArgumentException)

        when:
        TreeBuilder.build { putPath 'a..b', 1 }

        then:
        IllegalArgumentException e5 = thrown()
        e5.message == "Path 'a..b' has a blank segment"
    }

    def 'changing a supplied Map or List after the build leaves the tree intact'() {
        given:
        Map labels = [app: 'sample']
        List items = [[key: 'one']]
        Map tree = TreeBuilder.build { put 'labels', labels; put 'items', items }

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
        Map tree = TreeBuilder.build {
            put 'name', name
            put 'data', ['one', 'two'].collect { String id -> TreeBuilder.build { put 'secretKey', id; putPath 'remoteRef.key', "$name/$id" } }
        }

        then:
        tree == [name: 'sample', data: [[secretKey: 'one', remoteRef: [key: 'sample/one']], [secretKey: 'two', remoteRef: [key: 'sample/two']]]]
    }

    def 'a namespaced custom resource without a target class renders with the literal annotation key'() {
        given:
        Map document = TreeBuilder.build {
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
                put 'data', [TreeBuilder.build { put 'secretKey', 'password'; putPath 'remoteRef.key', 'sample/password' }]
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

    def 'repeated nest blocks add distinct children, but a supplied Map is a complete value'() {
        when:
        Map tree = TreeBuilder.build {
            nest('spec') { put 'a', 1 }
            nest('spec') { put 'b', 2 }
            put 'supplied', [x: 1]
        }

        then:
        tree == [spec: [a: 1, b: 2], supplied: [x: 1]]

        when:
        TreeBuilder.build { put 'supplied', [x: 1]; putPath 'supplied.y', 2 }

        then:
        IllegalStateException e = thrown()
        e.message == "Key 'supplied' holds a value and is also a parent of 'supplied.y'"
    }

    // Distinct key types must reach the builder to test the collision after normalization.
    @SuppressWarnings("groovydre:S8320")
    def 'a String and a GString key with the same text are rejected with the path, also when the first value is null'() {
        given:
        String id = 'one'

        when:
        TreeBuilder.build { put 'map', [(first): firstValue, ("k-$id"): 'second'] }

        then:
        def e = thrown(IllegalArgumentException)
        e.message == 'map/k-one: duplicate Map key after String conversion'

        where:
        first   | firstValue
        'k-one' | 'first'
        'k-one' | null
    }

    // The interpolated key exercises the conversion this test asserts.
    @SuppressWarnings("groovydre:S8320")
    def 'GString values and keys become Strings, and supplied values are checked with their path'() {
        given:
        String id = 'one'

        when:
        Map tree = TreeBuilder.build { put 'name', "sample-$id"; put 'list', ["x-$id"]; put 'map', ["k-$id": "v-$id"] }

        then:
        tree == [name: 'sample-one', list: ['x-one'], map: ['k-one': 'v-one']]
        tree.name.class == String
        tree.list[0].class == String
        tree.map.keySet().first().class == String
    }

    def 'rejected values name their path and leave no empty branches behind'() {
        given:
        Map tree

        when:
        tree = TreeBuilder.build {
            put 'kept', 1
            try { putPath 'a.b.c', value } catch (IllegalArgumentException e) { put 'message', e.message }
            try { nest('n') { put 'v', value } } catch (IllegalArgumentException e) { put 'message2', e.message }
        }

        then:
        tree.keySet().toList() == ['kept', 'message', 'message2']
        tree.message.startsWith('a.b.c')
        tree.message.contains(expected)
        !tree.containsKey('a')
        !tree.containsKey('n')

        where:
        value                     | expected
        new Object()              | 'not a JSON value tree'
        new Date()               | 'not a JSON value tree'
        Double.NaN                | 'non-finite number'
        Double.POSITIVE_INFINITY  | 'non-finite number'
        [(1): 'x']                | 'non-String Map key'
        cyclic()                  | 'cyclic value tree'
    }

    def 'the built tree is detached and keeps order'() {
        when:
        Map tree = TreeBuilder.build { put 'b', 1; put 'a', [z: 1, y: 2] }
        tree.c = 3

        then:
        thrown(UnsupportedOperationException)
        TreeBuilder.build { put 'b', 1; put 'a', [z: 1, y: 2] }.a.keySet().toList() == ['z', 'y']
    }

    private static Map cyclic() {
        Map map = [:]
        map.self = map
        map
    }
}
