// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.ProjectValues
import io.schelm.projection.Projection

@Projection
class SeparateScalarMisuse {
    @Donor Inputs source
    @ProjectValues(value = { source.host }, each = { it }) String scalar
}
