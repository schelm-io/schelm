// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Canvas

@Canvas
class ComputedMember {
    @Donor ComputedInputs app
    @From({ app.renderLable() }) String label
}
