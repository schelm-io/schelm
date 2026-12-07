// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Take
import io.schelm.projection.Projection

@Projection
class ComputedMember {
    @Donor ComputedInputs app
    @Take({ app.renderLable() }) String label
}
