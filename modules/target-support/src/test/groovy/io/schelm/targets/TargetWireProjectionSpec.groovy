// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets

import io.schelm.targets.TargetWireProjection.EntrySelection
import spock.lang.Specification

class TargetWireProjectionSpec extends Specification {
    def 'resource entry #entry projects the same child in postorder for every wire occurrence'() {
        given:
        List<String> calls = []
        List<Map> snapshots = []
        List<Integer> positions = [1]
        def child = new SelectableChild(
            entriesSlot: new ProjectionItems(elements: [
                new SelectableChild(enabled: true, entriesState: PresenceState.ABSENT, selector: { fields, childPath -> calls.add(childPath); null }),
                new WireChild()
            ]),
            selector: { fields, childPath ->
                calls.add(childPath)
                snapshots.add(fields)
                new EntrySelection('entry/list~', positions)
            }
        )
        def resource = new ProjectionResource(child: child, listSlot: new ProjectionItems(elements: [child, child]))

        when:
        def document = entry.call(resource)
        positions.clear()

        then:
        calls == ['/a', '/list/0', '/list/1'].collectMany { prefix ->
            [path + prefix + '/entry~1list~0/0', path + prefix]
        }
        document.keySet().toList() == ['a', 'apiVersion', 'kind', 'list']
        document.apiVersion == 'example.io/v1'
        document.kind == 'Projection'
        document.a.keySet().toList() == ['enabled', 'entry/list~', 'note']
        document.a == [enabled: false, ('entry/list~'): [[enabled: false, note: null]], note: null]
        document.list == [document.a, document.a]
        snapshots.every { it.'entry/list~' == [[enabled: true, note: null], [enabled: false, note: null]] }
        document.a.'entry/list~'[0].is(snapshots[0].'entry/list~'[1])
        child.entriesSlot.elements.size() == 2

        where:
        [entry, path] << [
            [{ TargetWire.resourceDocument(it) }, ''],
            [{ TargetWire.document(it) }, ''],
            [{ TargetWire.document(it, '/custom') }, '/custom']
        ]
    }

    def 'nested selection is visible to the parent selector and all snapshots are immutable'() {
        given:
        Map snapshot
        def child = new SelectableChild(
            entriesSlot: new ProjectionItems(elements: [
                new SelectableChild(entriesSlot: new ProjectionItems(elements: [new WireChild()]),
                    selector: { fields, path -> new EntrySelection('entry/list~', []) })
            ]),
            selector: { fields, path -> snapshot = fields; new EntrySelection('entry/list~', [0]) }
        )

        when:
        def document = TargetWire.resourceDocument(new ProjectionResource(child: child))
        snapshot.put('note', 'changed')

        then:
        thrown(UnsupportedOperationException)
        snapshot.'entry/list~'[0].'entry/list~' == []

        when:
        snapshot.'entry/list~'[0].put('enabled', true)

        then:
        thrown(UnsupportedOperationException)

        when:
        snapshot.'entry/list~'[0].'entry/list~'.add([:])

        then:
        thrown(UnsupportedOperationException)

        when:
        document.a.'entry/list~'.clear()

        then:
        thrown(UnsupportedOperationException)

        when:
        document.a.put('kind', 'changed')

        then:
        thrown(UnsupportedOperationException)
    }

    def 'unannotated top-level documents stay authored through nested and annotated objects'() {
        given:
        def child = new SelectableChild(
            entriesSlot: new ProjectionItems(elements: [new WireChild(), new WireChild()]),
            selector: { fields, path -> throw new AssertionError(path) }
        )
        def annotation = new AnnotatedProjectionChild(entriesSlot: new ProjectionItems(elements: [child]))
        def payload = new ProjectionPayload(child: child, listSlot: new ProjectionItems(elements: [annotation]))

        expect:
        TargetWire.document(child).'entry/list~'.size() == 2
        TargetWire.document(payload, '/raw').a.'entry/list~'.size() == 2
        TargetWire.document(payload).list[0].'entry/list~'[0].'entry/list~'.size() == 2

        when:
        TargetWire.resourceDocument(payload)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('directly declare @TargetResource')
    }

    def 'annotated child keeps its intrinsic identity and only its unannotated descendant selects'() {
        given:
        def child = new SelectableChild(
            entriesSlot: new ProjectionItems(elements: [new WireChild()]),
            selector: { fields, path -> new EntrySelection('entry/list~', []) }
        )
        def annotation = new AnnotatedProjectionChild(entriesSlot: new ProjectionItems(elements: [child]))

        expect:
        TargetWire.resourceDocument(new ProjectionResource(child: annotation)).a ==
            [apiVersion: 'example.io/v1', enabled: false, ('entry/list~'): [
                [enabled: false, ('entry/list~'): [], note: null]
            ], kind: 'Nested', note: null]
        TargetWire.resourceDocument(new ProjectionResource(child: new WireChild())).a == [enabled: false, note: null]
    }

    def 'bad selection #wireName at #state with #positions fails at the child field'() {
        given:
        def child = new SelectableChild(
            entriesState: state,
            entriesSlot: new ProjectionItems(elements: [new WireChild(), new WireChild()]),
            selector: { fields, path -> new EntrySelection(wireName, positions) }
        )

        when:
        TargetWire.document(new ProjectionResource(child: child), '/root')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('/root/a')
        failure.message.contains(diagnostic)

        where:
        wireName      | state               | positions   | diagnostic
        'entriesSlot' | PresenceState.VALUE | [0]         | 'unknown selected wire field'
        null          | PresenceState.VALUE | [0]         | 'unknown selected wire field'
        'enabled'     | PresenceState.VALUE | [0]         | 'requires an OBJECT_LIST'
        'entry/list~' | PresenceState.ABSENT | []          | 'requires a present object list'
        'entry/list~' | PresenceState.NULL  | []          | 'requires a present object list'
        'entry/list~' | PresenceState.VALUE | null        | 'requires non-null positions'
        'entry/list~' | PresenceState.VALUE | [null]      | 'requires non-null positions'
        'entry/list~' | PresenceState.VALUE | ['0']       | 'positions must be integers'
        'entry/list~' | PresenceState.VALUE | [-1]        | 'positions must be integers'
        'entry/list~' | PresenceState.VALUE | [0, 0]      | 'positions must be integers'
        'entry/list~' | PresenceState.VALUE | [1, 0]      | 'positions must be integers'
        'entry/list~' | PresenceState.VALUE | [2]         | 'positions must be integers'
    }
}

class ProjectionItems {
    List<WireChild> elements
}

class SelectableChild extends WireChild implements TargetWireProjection {
    @TargetField(name = 'entry/list~', operation = 'entries', presence = 'entriesState', schemaPath = '/entries',
        shape = FieldShape.OBJECT_LIST, valueType = WireChild, nullable = true)
    ProjectionItems entriesSlot
    PresenceState entriesState = PresenceState.VALUE
    Closure<EntrySelection> selector

    @Override
    EntrySelection selectEntries(Map<String, Object> fields, String path) { selector.call(fields, path) }
}

@TargetResource(apiVersion = 'example.io/v1', kind = 'Nested', scope = TargetResource.Scope.NAMESPACED,
    schemaSha256 = TargetResourceWireSpec.ORIGINAL)
class AnnotatedProjectionChild extends SelectableChild {
    AnnotatedProjectionChild() {
        selector = { fields, path -> throw new AssertionError(path) }
    }
}

class ProjectionPayload {
    @TargetField(name = 'a', operation = 'child', presence = 'valueState', schemaPath = '/a',
        shape = FieldShape.OBJECT, valueType = WireChild)
    WireChild child
    @TargetField(name = 'list', operation = 'list', presence = 'listState', schemaPath = '/list',
        shape = FieldShape.OBJECT_LIST, valueType = WireChild)
    ProjectionItems listSlot
    PresenceState getValueState() { PresenceState.VALUE }
    PresenceState getListState() { listSlot == null ? PresenceState.ABSENT : PresenceState.VALUE }
}

@TargetResource(apiVersion = 'example.io/v1', kind = 'Projection', scope = TargetResource.Scope.NAMESPACED,
    schemaSha256 = TargetResourceWireSpec.ORIGINAL)
class ProjectionResource extends ProjectionPayload implements TargetWireProjection {
    @Override
    EntrySelection selectEntries(Map<String, Object> fields, String path) { throw new AssertionError(path) }
}
