// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.From

class OrphanRole {
    @From({ resolved.name }) String name
}

@Canvas
class InvalidRole {
    @Donor Resolved resolved
    @Donor @From({ resolved }) static Resolved conflicting
    @From({ resolved.name }) static String name
}
