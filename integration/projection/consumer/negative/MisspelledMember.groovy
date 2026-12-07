// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.Take

@Canvas
class MisspelledMember {
    @Donor Resolved resolved
    @Take({ resolved.nmae }) String name
}
