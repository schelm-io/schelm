// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import spock.lang.Specification
import spock.lang.TempDir

/** Bounded Model-input policy; no claim of general YAML dialect or roundtrip support. */
class YamlConstructsSpec extends Specification {
    @TempDir File directory

    def 'unsupported #construct rejects instead of becoming misleading Model data'() {
        given:
        File source = yaml(text)
        LoaderTrace.events.clear()

        when:
        ModelFileLoader.load(LoaderInput, source)

        then:
        IllegalArgumentException failure = thrown()
        failure.message.contains(source.absolutePath + '#')
        failure.message.contains('line ')
        LoaderTrace.events.empty

        where:
        construct             | text
        'scalar anchor'       | 'note: &shared authored\n'
        'mapping anchor'      | 'note: &shared {value: authored}\n'
        'scalar alias'        | 'note: *shared\n'
        'recursive alias'     | 'note: &shared [*shared]\n'
        'merge map'           | 'note: {<<: {name: authored}}\n'
        'explicit merge key'  | 'note: {!!merge other: {name: authored}}\n'
        'custom scalar tag'   | 'note: !custom authored\n'
        'custom collection'   | 'note: !custom {name: authored}\n'
        'set tag'             | 'note: !!set {name: null}\n'
        'mismatched bool'     | 'note: !!bool authored\n'
        'mismatched null'     | 'note: !!null authored\n'
        'mismatched str'      | 'note: !!str {name: authored}\n'
        'integer key'         | 'note: {42: authored}\n'
        'boolean key'         | 'note: {false: authored}\n'
        'null key'            | 'note: {null: authored}\n'
        'timestamp key'       | 'note: {2026-11-28: authored}\n'
        'explicit typed key'  | 'note: {!!int "42": authored}\n'
        'complex key'         | 'note: {? [a, b]: authored}\n'
        'multiple documents'  | 'note: first\n---\nnote: second\n'
    }

    def 'supported explicit tags timestamps and quoted literal keys retain their decoded values'() {
        when:
        Map input = ModelFileLoader.readYaml(yaml('''text: !!str 42
bool: !!bool false
nil: !!null null
integer: !!int 42
decimal: !!float 0.125
binary: !!binary SGVsbG8=
timestamp: 2026-11-28T10:15:30Z
date: 2026-11-28
explicitTimestamp: !!timestamp 2026-11-28T10:15:30Z
mapping: !!map {name: authored}
sequence: !!seq [authored]
keys:
  '<<': literal merge-looking key
  '42': quoted integer key
  !!str false: explicitly String key
explicitKeys:
  !!str <<: explicit literal merge-looking key
'''))

        then:
        input.text == '42'
        input.bool.is(false)
        input.containsKey('nil') && input.nil == null
        input.integer == 42
        input.decimal == new BigDecimal('0.125')
        input.binary == 'SGVsbG8='
        input.timestamp == '2026-11-28T10:15:30Z'
        input.date == '2026-11-28'
        input.explicitTimestamp == '2026-11-28T10:15:30Z'
        input.mapping == [name: 'authored']
        input.sequence == ['authored']
        input.keys == ['<<': 'literal merge-looking key', '42': 'quoted integer key', 'false': 'explicitly String key']
        input.explicitKeys == ['<<': 'explicit literal merge-looking key']
    }

    private File yaml(String text) {
        File source = new File(directory, 'constructs.yaml')
        source.setText(text, 'UTF-8')
        source
    }
}
