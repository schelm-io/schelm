// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.Take

@Canvas
class SelectorParameter {
    @Donor Resolved resolved
    @Take({ Resolved other -> other.name }) String name
}
