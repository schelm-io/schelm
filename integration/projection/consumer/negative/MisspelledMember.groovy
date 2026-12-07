// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.From

@Canvas
class MisspelledMember {
    @Donor Resolved resolved
    @From({ resolved.nmae }) String name
}
