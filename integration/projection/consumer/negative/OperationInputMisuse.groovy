// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Project
import io.schelm.projection.Canvas

@Canvas
class OperationInputMisuse {
    @Donor Catalog source
    @From({ source.topics }) @Project({ it.name }) int implicitWhole
    @From({ source.endpoint.host }) @Project({ List<Topic> input -> input.size() }) int wrongScalarType
}
