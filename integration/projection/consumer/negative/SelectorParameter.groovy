// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.From

@Canvas
class SelectorParameter {
    @Donor Resolved resolved
    @From({ Resolved other -> other.name }) String name
}
