// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution

import com.blackbuild.klum.ast.yaml.KlumYamlException
import groovy.json.JsonOutput
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class ProductDescriptorWriterSpec extends Specification {
    @TempDir Path temporary

    static Map contract() { ProductDescriptorSpec.contract() }

    static Map declaredInputContract() {
        contract() + [inputs: [catalog: [type: 'example.Catalog', jar: 'lib/schema.jar',
            schemas: ['example.Catalog.schema.json'], required: true]]]
    }

    static byte[] excessiveDepth() {
        Object value = 'leaf'
        13.times { value = [nested: value] }
        JsonOutput.toJson(value).getBytes('UTF-8')
    }

    static void assertOrdered(Object expected, Object actual) {
        if (expected instanceof Map) {
            assert actual instanceof Map
            assert expected.keySet().toList() == actual.keySet().toList()
            expected.each { key, value -> assertOrdered(value, actual[key]) }
        } else if (expected instanceof List) {
            assert actual instanceof List
            assert expected.size() == actual.size()
            expected.indices.each { index -> assertOrdered(expected[index], actual[index]) }
        } else {
            assert expected == actual
            assert expected?.getClass() == actual?.getClass()
        }
    }

    List<Throwable> rejectWithoutMutation(byte[] bytes, String label) {
        Path base = temporary.resolve(label)
        Files.createDirectories(base)
        Path input = base.resolve('input.json')
        Files.write(input, bytes)
        List<Throwable> failures = []
        [false, true].each { existing ->
            Path output = base.resolve(existing ? 'existing/package.yaml' : 'absent-parent/package.yaml')
            if (existing) {
                Files.createDirectories(output.parent)
                Files.writeString(output, 'previous descriptor')
            }
            Throwable failure = null
            try {
                PackageDescriptorWriter.main([input.toString(), output.toString()] as String[])
            } catch (IllegalArgumentException rejected) {
                failure = rejected
            }
            assert failure != null
            if (existing) {
                assert Files.readString(output) == 'previous descriptor'
            } else {
                assert !Files.exists(output)
                assert !Files.exists(output.parent)
            }
            failures.add(failure)
        }
        failures
    }

    def 'writer preserves recursive projected order and ambiguous String input names through actual writer'() {
        given:
        Map supplied = contract()
        supplied.inputs = [:]
        ['yes', 'on', 'y', 'n', 'null', 'true', 'False', 'OFF', 'catalog'].eachWithIndex { name, index ->
            supplied.inputs[name] = [type: "example.Input${index}".toString(), jar: 'lib/schema.jar',
                schemas: ["example.Input${index}.schema.json".toString()], required: index % 2 == 0]
        }
        Map expected = ProductDescriptor.fromStruct(supplied, 'expected projection').toStruct()
        Path input = temporary.resolve('input.json')
        Path output = temporary.resolve('output/package.yaml')
        Files.writeString(input, JsonOutput.toJson(supplied))

        when:
        PackageDescriptorWriter.main([input.toString(), output.toString()] as String[])
        Map actual = ProductDescriptor.read(Files.readAllBytes(output), 'emitted descriptor').toStruct()

        then:
        assertOrdered(expected, actual)
        actual.inputs.keySet().toList() == ['yes', 'on', 'y', 'n', 'null', 'true', 'False', 'OFF', 'catalog']
        actual.inputs.values()*.required == [true, false, true, false, true, false, true, false, true]
        !Files.readString(output).startsWith('---')
    }

    def 'writer rejects malformed scalar or output expansion before creation or replacement: #problem'() {
        given:
        Map supplied = contract()
        supplied.id = value
        byte[] bytes = JsonOutput.toJson(supplied).getBytes('UTF-8')
        assert bytes.length <= ProductArchive.MAX_DESCRIPTOR_BYTES
        assert ProductDescriptor.fromStruct(supplied, 'admitted source').toStruct().id == value

        when:
        List<Throwable> failures = rejectWithoutMutation(bytes, problem)

        then:
        failures.every { it instanceof KlumYamlException }
        failures.every { it.operation == KlumYamlException.Operation.EMIT && it.reason == reason }

        where:
        problem             | value                                 | reason
        'malformed-unicode' | new String([(char) 0xd800] as char[])  | KlumYamlException.Reason.ENCODING
        'output-expansion'  | (('x\n' * 18000) + 'x')                        | KlumYamlException.Reason.LIMIT
    }

    def 'original reader rejection preserves absent and existing destinations: #problem'() {
        when:
        List<Throwable> failures = rejectWithoutMutation(bytes, problem)

        then:
        failures.every { (it.message + '\n' + (it.cause?.message ?: '')).contains(fact) }
        failures.every { !(it instanceof KlumYamlException) }

        where:
        problem             | bytes                                                                                               | fact
        'uppercase-boolean' | JsonOutput.toJson(declaredInputContract()).replace('"required":true', '"required":True').getBytes('UTF-8') | 'Expected literal true or false Boolean'
        'malformed-utf8'    | [(byte) 0xc3, (byte) 0x28] as byte[]                                                                | 'Invalid product descriptor'
        'input-size'        | (' ' * (ProductArchive.MAX_DESCRIPTOR_BYTES + 1)).getBytes('UTF-8')                                    | 'Excessive product descriptor size'
        'input-depth'       | excessiveDepth()                                                                                    | 'Excessive YAML nesting'
    }

    def 'actual writer accepts the exact descriptor input-byte ceiling'() {
        given:
        Map supplied = contract()
        byte[] bytes = JsonOutput.toJson(supplied).padRight(ProductArchive.MAX_DESCRIPTOR_BYTES, ' ').getBytes('UTF-8')
        assert bytes.length == ProductArchive.MAX_DESCRIPTOR_BYTES
        Path input = temporary.resolve('ceiling.json')
        Path output = temporary.resolve('accepted/package.yaml')
        Files.write(input, bytes)

        when:
        PackageDescriptorWriter.main([input.toString(), output.toString()] as String[])

        then:
        assertOrdered(ProductDescriptor.fromStruct(supplied, 'expected').toStruct(),
            ProductDescriptor.read(Files.readAllBytes(output), 'actual').toStruct())
        Files.size(output) <= ProductArchive.MAX_DESCRIPTOR_BYTES
    }
}
