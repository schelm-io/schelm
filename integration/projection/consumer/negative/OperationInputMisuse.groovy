// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class OperationInputMisuse {
    @Donor Catalog source
    @From({ source.topics }) @Project({ it.size() }) int implicitWhole
    @From({ source.endpoint.host }) @Project(value = { it.size() }, wholeCollection = true) int wholeScalar
}
