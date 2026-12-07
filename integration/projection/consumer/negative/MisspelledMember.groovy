// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Projection
import io.schelm.projection.Take

@Projection
class MisspelledMember {
    @Donor Resolved resolved
    @Take({ resolved.nmae }) String name
}
