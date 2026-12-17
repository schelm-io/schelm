// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets

import spock.lang.Specification

class TargetWireSpec extends Specification {
    def 'helper-only root and nested subclasses retain the same public getters and wire data'() {
        given:
        def base = new WireRoot(new WireChild())
        def expected = [child: [enabled: false, note: null], count: 0, items: ['z', 'a'],
                        labels: [z: 'last', a: 'first']]

        expect:
        TargetWire.document(base) == expected
        TargetWire.document(target) == expected
        TargetWire.document(target).keySet().toList() == ['child', 'count', 'items', 'labels']
        TargetWire.document(target).labels.keySet().toList() == ['z', 'a']
        TargetWire.presence(target.child, 'note') == PresenceState.NULL
        TargetWire.presence(target.child, 'optional') == PresenceState.ABSENT

        where:
        target << [new WireRootHelper(new WireChild()), new WireRoot(new WireChildHelper())]
    }

    def 'an inherited field can be added without changing alphabetical wire order'() {
        expect:
        TargetWire.document(new WireChildWithField()).keySet().toList() == ['added', 'enabled', 'note']
        TargetWire.document(new WireChildWithField()).added == ''
    }

    def 'inherited required, nullable and VALUE checks report the nested path'() {
        when:
        TargetWire.document(new WireRoot(new WireChildHelper(enabledState: state, enabled: value)))

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('/child/enabled: ' + diagnostic)

        where:
        state                | value | diagnostic
        PresenceState.ABSENT | false | 'required field is absent'
        PresenceState.NULL   | false | 'field is not nullable'
        PresenceState.VALUE  | null  | 'VALUE state has no payload'
    }

    def 'wire selection rejects ambiguous declarations before reading any getter'() {
        when:
        TargetWire.fields(type)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains(diagnostic)

        where:
        type                 | diagnostic
        HiddenField          | 'shadowed target field'
        ConflictingMetadata  | 'shadowed target field'
        DuplicateWireName    | "duplicate wire name 'enabled'"
        Object               | 'not a generated selected target'
    }
}

class WireRoot {
    @TargetField(name = 'labels', operation = 'labels', presence = 'valueState', schemaPath = '/labels',
        shape = FieldShape.MAP, valueType = String)
    private Map<String, String> labels = [z: 'last', a: 'first']
    @TargetField(name = 'items', operation = 'items', presence = 'valueState', schemaPath = '/items',
        shape = FieldShape.SCALAR_LIST, valueType = String)
    private Items items = new Items(elements: ['z', 'a'])
    @TargetField(name = 'count', operation = 'count', presence = 'valueState', schemaPath = '/count',
        shape = FieldShape.SCALAR, valueType = Integer)
    private Integer count = 0
    @TargetField(name = 'child', operation = 'child', presence = 'valueState', schemaPath = '/child',
        shape = FieldShape.OBJECT, valueType = WireChild)
    final WireChild child

    WireRoot(WireChild child) { this.child = child }
    Map<String, String> getLabels() { labels }
    Items getItems() { items }
    Integer getCount() { count }
    PresenceState getValueState() { PresenceState.VALUE }

    static class Items { List<String> elements }
}

class WireRootHelper extends WireRoot {
    WireRootHelper(WireChild child) { super(child) }
}

class WireChild {
    @TargetField(name = 'enabled', operation = 'enabled', presence = 'enabledState', schemaPath = '/enabled',
        shape = FieldShape.SCALAR, valueType = Boolean, required = true)
    Boolean enabled = false
    @TargetField(name = 'note', operation = 'note', presence = 'nullState', schemaPath = '/note',
        shape = FieldShape.SCALAR, valueType = String, nullable = true)
    String note
    @TargetField(name = 'optional', operation = 'optional', presence = 'absentState', schemaPath = '/optional',
        shape = FieldShape.SCALAR, valueType = String)
    String optional
    PresenceState enabledState = PresenceState.VALUE
    PresenceState getValueState() { PresenceState.VALUE }
    PresenceState getNullState() { PresenceState.NULL }
    PresenceState getAbsentState() { PresenceState.ABSENT }
}

class WireChildHelper extends WireChild {}

class WireChildWithField extends WireChild {
    @TargetField(name = 'added', operation = 'added', presence = 'valueState', schemaPath = '/added',
        shape = FieldShape.SCALAR, valueType = String)
    String added = ''
}

class HiddenField extends WireChild { private Boolean enabled }

class ConflictingMetadata extends WireChild {
    @TargetField(name = 'enabled', operation = 'enabled', presence = 'enabledState', schemaPath = '/enabled',
        shape = FieldShape.SCALAR, valueType = Boolean, nullable = true)
    Boolean enabled
}

class DuplicateWireName extends WireChild {
    @TargetField(name = 'enabled', operation = 'other', presence = 'enabledState', schemaPath = '/enabled',
        shape = FieldShape.SCALAR, valueType = Boolean)
    Boolean other
}
