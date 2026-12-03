// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import spock.lang.Specification
import spock.lang.TempDir

class YamlNumbersSpec extends Specification {
    @TempDir File directory

    def 'authored numeric literals remain exact before any model construction'() {
        given:
        File source = yaml('''large: 9007199254740993
beyondLong: 123456789012345678901234567890
decimal: 0.12345678901234567890123456789
''')

        when:
        Map parsed = ModelFileLoader.readYaml(source)

        then:
        parsed.large == new BigInteger('9007199254740993')
        parsed.beyondLong == new BigInteger('123456789012345678901234567890')
        parsed.decimal == new BigDecimal('0.12345678901234567890123456789')
    }

    def 'integer #literal has its authored exact value'() {
        expect:
        ModelFileLoader.readYaml(yaml("value: $literal\n")).value == new BigInteger(literal)

        where:
        literal << ['0', '-1', '2147483647', '2147483648', '-2147483648', '-2147483649',
                    '9007199254740993', '9223372036854775807', '-9223372036854775808',
                    '9223372036854775808', '-9223372036854775809', '18446744073709551615',
                    '-123456789012345678901234567890', '9' * 1000, '-' + '9' * 999]
    }

    def 'decimal #literal remains exact without a binary floating point intermediate'() {
        expect:
        ModelFileLoader.readYaml(yaml("value: $literal\n")).value == new BigDecimal(literal)

        where:
        literal << ['0.0', '-0.0', '-1234567890.12345678901234567890123456789',
                    '0.12345678901234567890123456789', '1e1000', '1e-1000',
                    '1.' + '2' * 998, '0.' + '0' * 997 + '1']
    }

    def 'oversized or invalid numeric #description rejects at its safe source and nested path'() {
        when:
        ModelFileLoader.readYaml(yaml("outer:\n  'a/b~c':\n    - $literal\n"))

        then:
        IllegalArgumentException failure = thrown()
        failure.message.contains('numbers.yaml#/outer/a~1b~0c/0')
        failure.message.contains('line ')
        failure.cause instanceof com.fasterxml.jackson.core.JsonProcessingException
        failure.cause.cause == null
        !failure.cause.message.contains(literal)
        !failure.message.contains(literal)

        where:
        description          | literal
        'positive integer'   | '9' * 1001
        'negative integer'   | '-' + '9' * 1000
        'underscored integer'| '1_' * 500 + '1'
        'radix integer'      | '0x' + 'f' * 1001
        'decimal text'       | '1.' + '2' * 999
        'positive exponent'  | '1e1001'
        'negative exponent'  | '1e-1001'
        'scale overflow'     | '1e2147483648'
        'scale minimum'      | '1e-2147483647'
        'exponent overflow'  | '1e9999999999999999999999999999999'
        'infinity'           | '.inf'
        'negative infinity'  | '-.Inf'
        'not a number'       | '.NaN'
        'tagged malformed'   | '!!float secret-invalid-number'
        'tagged integer'     | '!!int secret-invalid-number'
        'tagged exponent'    | "!!int '1e1001'"
    }

    def 'strings scalar kinds empty values UTF-8 and existing YAML number spellings survive'() {
        when:
        Map parsed = ModelFileLoader.readYaml(yaml('''text: "123456789012345678901234567890"
decimalText: '0.12345678901234567890123456789'
exponentText: '1e9999999999999999'
'off': false
zero: 0
negative: -12
empty: ''
nil: null
map: {}
list: []
utf8: Grüße 東京
radix: [0xff, 0b1010, 012, 1_000, 1_2.3_4]
tagged: [!!int '123456789012345678901234567890', !!float '0.12345678901234567890123456789']
binary: !!binary |
  SGVs
  bG8=
'''))

        then:
        parsed.text instanceof String
        parsed.text == '123456789012345678901234567890'
        parsed.decimalText == '0.12345678901234567890123456789'
        parsed.exponentText == '1e9999999999999999'
        parsed.off.is(false)
        parsed.zero == 0
        parsed.negative == -12
        parsed.empty == ''
        parsed.containsKey('nil') && parsed.nil == null
        parsed.map == [:]
        parsed.list == []
        parsed.utf8 == 'Grüße 東京'
        parsed.radix == [255, 10, 10, 1000, new BigDecimal('12.34')]
        parsed.tagged == [new BigInteger('123456789012345678901234567890'), new BigDecimal('0.12345678901234567890123456789')]
        parsed.binary == 'SGVsbG8='
    }

    def 'typed load FromStruct and active applyStruct retain exact arbitrary precision leaves'() {
        given:
        File source = yaml('''integer: 123456789012345678901234567890
decimal: 0.12345678901234567890123456789
count: 0
ratio: 0.125
values:
  negative: -9223372036854775809
''')
        byte[] original = source.bytes
        Map parsed = ModelFileLoader.readYaml(source)

        when:
        def loaded = ModelFileLoader.load(ExactNumberInput, source)
        def constructed = ExactNumberInput.Create.FromStruct(parsed, source.absolutePath)
        def applied = ExactNumberInput.Create.With { applyStruct parsed, source.absolutePath }

        then:
        [loaded, constructed, applied].every {
            it.integer == new BigInteger('123456789012345678901234567890') &&
                it.decimal == new BigDecimal('0.12345678901234567890123456789') &&
                it.count == 0 && it.ratio == 0.125d &&
                it.values.negative == new BigInteger('-9223372036854775809')
        }
        source.bytes == original
        parsed.integer == new BigInteger('123456789012345678901234567890')
    }

    def 'codec acceptance does not remove target type range enforcement'() {
        given:
        File source = yaml('count: 2147483648\n')
        assert ModelFileLoader.readYaml(source).count == new BigInteger('2147483648')

        when:
        ModelFileLoader.load(ExactNumberInput, source)

        then:
        RuntimeException failure = thrown()
        failure.message.contains('/count')
        failure.message.contains(source.absolutePath)
    }

    def 'codec and target type acceptance do not remove completed Schema constraints'() {
        given:
        File source = yaml('maxRamPercentage: 101\n')
        assert ModelFileLoader.readYaml(source).maxRamPercentage == 101

        when:
        ModelFileLoader.load(JvmRuntimePolicy, source)

        then:
        com.blackbuild.klum.ast.runtime.validation.KlumValidationException failure = thrown()
        failure.message.contains('maxRamPercentage')
    }

    def 'a rejected numeric codec value runs no model lifecycle or override'() {
        given:
        LoaderTrace.events.clear()
        boolean overrideRan = false

        when:
        ModelFileLoader.load(LoaderInput, yaml('note: first\nnumber: 1e1001\n'), [:]) { overrideRan = true }

        then:
        thrown(IllegalArgumentException)
        LoaderTrace.events.empty
        !overrideRan
    }

    def 'malformed and non mapping input reject before construction'() {
        when:
        ModelFileLoader.readYaml(yaml(text))

        then:
        thrown(IllegalArgumentException)

        where:
        text << ['', '- 1\n', '42', 'value: [1,', 'a: 1\n---\nb: 2\n']
    }

    def 'diagnostics escape control characters and do not expose malformed values or snippets'() {
        when:
        ModelFileLoader.readYaml(yaml('"line\\nkey": !!float secret-value\n'))

        then:
        IllegalArgumentException failure = thrown()
        failure.message.contains('#/line\\u000akey')
        !failure.message.contains('\n')
        !failure.message.contains('secret-value')
        failure.cause instanceof com.fasterxml.jackson.core.JsonProcessingException
        failure.cause.cause == null
        !failure.cause.message.contains('secret-value')
        failure.cause.location.lineNr == 1
        failure.cause.location.contentReference().rawContent == null
    }

    private File yaml(String text) {
        File source = new File(directory, 'numbers.yaml')
        source.setText(text, 'UTF-8')
        source
    }
}

@DSL
class ExactNumberInput {
    BigInteger integer
    BigDecimal decimal
    Integer count
    Double ratio
    Map<String, BigInteger> values
}
