// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Canvas
import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Project

class MapperInput {
    List<String> list = []
    Map<String, String> map = [:]
    RuntimeException suppliedFailure

    String render(String input) {
        if (suppliedFailure != null) throw suppliedFailure
        input
    }
}

@Canvas
class MappedValues {
    @Donor MapperInput source
    @From({ source.list }) @Project({ source.render(it) }) List<String> list
    @From({ source.map }) @Project({ source.render(it) }) Map<String, String> map
}

class MapperFailureProbe {
    static void verify() {
        def failure = new IllegalStateException('mapper failure')
        [new MapperInput(list: ['value'], suppliedFailure: failure),
         new MapperInput(map: [key: 'value'], suppliedFailure: failure)].each { input ->
            try {
                new MappedValues(input)
                assert false: 'expected mapper failure'
            } catch (IllegalStateException actual) {
                assert actual.is(failure)
            }
        }
    }
}
