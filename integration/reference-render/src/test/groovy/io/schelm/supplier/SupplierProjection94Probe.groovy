// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.runtime.KlumFactory
import groovy.json.JsonOutput

import java.security.MessageDigest

/** Opt-in observations, never a requirement that a corrected upstream copy/API must fail. */
class SupplierProjection94Probe {
    static void main(String[] args) {
        def empty = NullableContainers.Create.With { entries = [:]; values = [] }
        def mapDonor = NullableContainers.Create.With { entries = [key: 'value'] }
        def listDonor = NullableContainers.Create.With { values = ['value'] }
        // Positive construction controls fail hard; the observations below have no required outcome.
        assert empty.entries == [:] && empty.values == []
        assert mapDonor.entries == [key: 'value'] && mapDonor.values == null
        assert listDonor.entries == null && listDonor.values == ['value']

        Map report = [java: System.getProperty('java.version'), groovy: GroovySystem.version,
            artifacts: [DSL, KlumFactory, GroovyObject].collectEntries { type ->
                File jar = new File(type.protectionDomain.codeSource.location.toURI())
                [(type.name): [jar: jar.name,
                    sha256: MessageDigest.getInstance('SHA-256').digest(jar.bytes).encodeHex().toString()]]
            }, controls: [explicitEmpty: values(empty), populatedMap: values(mapDonor),
                          populatedList: values(listDonor)], observations: [:]]

        observe(report, 'populatedNullableMapCopy', [NullPointerException]) {
            values(NullableContainers.Create.With(copyFrom: mapDonor) {})
        }
        observe(report, 'populatedNullableListCopy', [NullPointerException]) {
            values(NullableContainers.Create.With(copyFrom: listDonor) {})
        }
        observe(report, 'explicitEmptyNullableCopy', [NullPointerException]) {
            values(NullableContainers.Create.With(copyFrom: empty) {})
        }
        observe(report, 'emptyNamedCollections', [GroovyRuntimeException]) {
            values(NullableContainers.Create.With(entries: [:], values: []) {})
        }
        observe(report, 'explicitNullMapArgument', [GroovyRuntimeException]) {
            values(NullableContainers.Create.With(entries: null) {})
        }
        assert empty.entries == [:] && empty.values == []
        assert mapDonor.entries == [key: 'value'] && mapDonor.values == null
        assert listDonor.entries == null && listDonor.values == ['value']

        File output = new File(args[0])
        output.parentFile.mkdirs()
        output.text = JsonOutput.prettyPrint(JsonOutput.toJson(report)) + '\n'
        println output.text
    }

    private static Map values(NullableContainers model) {
        [entries: model.entries, values: model.values]
    }

    private static void observe(Map report, String name, List<Class> observedFailures, Closure operation) {
        try {
            report.observations[name] = [status: 'accepted', value: operation.call()]
        } catch (RuntimeException failure) {
            // Report the known failure families; unrelated execution errors still fail this opt-in probe.
            if (!observedFailures.any { it.isInstance(failure) }) throw failure
            report.observations[name] = [status: 'rejected', type: failure.class.name, message: failure.message]
        }
    }
}
