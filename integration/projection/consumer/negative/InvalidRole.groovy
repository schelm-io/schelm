// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Projection
import io.schelm.projection.Take

class OrphanRole {
    @Take({ resolved.name }) String name
}

@Projection
class InvalidRole {
    @Donor Resolved resolved
    @Donor @Take({ resolved }) static Resolved conflicting
    @Take({ resolved.name }) static String name
}
