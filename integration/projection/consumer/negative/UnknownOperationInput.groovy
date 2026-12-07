// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.*

class UnknownInputs {
    List<?> topics
    Map indexed
}

@Canvas
class UnknownOperationInput {
    @Donor UnknownInputs source
    @From({ source.topics }) @Project({ Object input -> input.toString() }) List<String> wildcardInput
    @From({ source.indexed }) @Project({ Object input -> input.toString() }) Map<String, String> rawInput
}
