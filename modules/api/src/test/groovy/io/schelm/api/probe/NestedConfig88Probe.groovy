// SPDX-License-Identifier: Apache-2.0
package io.schelm.api.probe

import com.blackbuild.klum.ast.Builder
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Struct
import io.schelm.api.ModelFileLoader

/** Native #88 contract, exercised by check and the complete qualification. */
class NestedConfig88Probe {
    static void main(String[] args) {
        File output = new File(args[0]); output.mkdirs()
        File source = new File(NestedConfig88Probe.getResource('/nested-config-88.yaml').toURI())
        Map input = ModelFileLoader.readYaml(source)
        Map data = input.springConfig
        def loaded = ModelFileLoader.load(RawConfig88, source)
        assert loaded.springConfig == data
        assert loaded.springConfig.numericLooking instanceof String
        assert loaded.springConfig.feature.enabled.is(false)
        assert loaded.springConfig.feature.retries instanceof BigInteger
        assert loaded.springConfig.keySet().toList() == data.keySet().toList()
        assert !loaded.springConfig.is(data)
        assert !loaded.springConfig.server.is(data.server)
        assert !loaded.springConfig.endpoints.is(data.endpoints)
        assert RawConfig88.Create.FromStruct(input).springConfig == data
        assert RawConfig88.Create.With { applyStruct input }.springConfig == data
        assert RawConfig88.Create.With { springConfig data }.springConfig == ([initial: true] + data)
        assert RawConfig88.Create.With { applyStruct input; applyStruct([:]) }.springConfig == data
        Map typedInput = [springConfig: [server: [port: 8080], feature: [retries: 0]]]
        assert TypedConfig88.Create.FromStruct(typedInput).springConfig == typedInput.springConfig
        // Ordinary typed Map population keeps existing entries on an empty payload.
        assert TypedConfig88.Create.With { applyStruct typedInput; applyStruct([springConfig: [:]]) }.springConfig == typedInput.springConfig
        assert OperationConfig88.Create.FromStruct(input).values == data
        assert ModelFileLoader.load(OperationConfig88, source).values == data
        assert RawConfig88.Create.FromStruct([:]).springConfig == [initial: true]
        assert RawConfig88.Create.FromStruct([springConfig: [:]]).springConfig == [:]
        assert RawConfig88.Create.With { applyStruct input; applyStruct([springConfig: [:]]) }.springConfig == [:]
        def copied = RawConfig88.Create.With { copyFrom loaded }
        assert copied.springConfig == loaded.springConfig
        assert !copied.springConfig.server.is(loaded.springConfig.server)
        def template = RawConfig88.Create.Template.FromStruct(input)
        def templated = RawConfig88.Template.With(template) { RawConfig88.Create.With {} }
        assert templated.springConfig == loaded.springConfig
        assert !templated.springConfig.endpoints.is(template.springConfig.endpoints)
        // Ordinary Map copy retains its existing default merge semantics; Struct replacement is distinct.
        def emptyDonor = RawConfig88.Create.FromStruct([springConfig: [:]])
        def merged = RawConfig88.Create.With { applyStruct input; copyFrom emptyDonor }
        assert merged.springConfig == data
        def repeated = [v: [1, null, false]]
        def fresh = RawConfig88.Create.FromStruct([springConfig: [a: repeated, b: repeated]])
        assert !fresh.springConfig.a.is(fresh.springConfig.b)
        assert !fresh.springConfig.a.v.is(fresh.springConfig.b.v)
        Map numbers = [byte: (byte) 1, short: (short) 2, int: 3, long: 4L,
                       huge: new BigInteger('123456789012345678901234567890'),
                       decimal: new BigDecimal('0.12345678901234567890123456789'),
                       double: 0.1d, float: 0.1f, nested: [null, [:], []]]
        def numeric = RawConfig88.Create.FromStruct([springConfig: numbers]).springConfig
        assert numeric.int instanceof BigInteger
        assert numeric.huge == numbers.huge && numeric.decimal == numbers.decimal
        assert numeric.double == new BigDecimal(0.1d)
        assert numeric.float == new BigDecimal((double) 0.1f)
        def cycle = [:]; cycle.self = cycle
        def bad = [null, [], 'text', 1, [(1): 'bad'], [nested: new Object()], [nested: String],
                   [nested: Double.NaN], [nested: Float.POSITIVE_INFINITY], [nested: new java.util.concurrent.atomic.AtomicInteger(1)], cycle]
        bad.each { payload ->
            reject { RawConfig88.Create.FromStruct([springConfig: payload], 'invalid.yaml') }
            reject { OperationConfig88.Create.FromStruct([springConfig: payload], 'invalid.yaml') }
        }
        def retained = RawConfig88.Create.With {
            applyStruct input
            try { applyStruct([springConfig: [nested: new Object()]], 'invalid.yaml'); assert false }
            catch (com.blackbuild.klum.ast.runtime.KlumModelException expected) { assert expected.message.contains('springConfig') }
        }
        assert retained.springConfig == data
        new File(output, 'passed.txt').text = 'Native RawData loader, factory, active Builder, copy/Template, numeric and rejection controls passed\n'
        println new File(output, 'passed.txt').text
    }
    private static void reject(Closure action) {
        try { action(); assert false: 'Invalid raw data was accepted' }
        catch (com.blackbuild.klum.ast.runtime.KlumModelException expected) { assert expected.message.contains('springConfig') }
    }
}

@DSL class RawConfig88 {
    @Struct.RawData Map<String, Object> springConfig = [initial: true]
}
@DSL class TypedConfig88 { Map<String, Map<String, Integer>> springConfig }
@DSL class OperationConfig88 {
    @Struct.Ignore Map<String, Object> values
    @Struct.RawData @Builder.Method
    void springConfig(Map<String, Object> config) { values config }
}
