// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.Take

@Canvas
class ScalarCoercion {
    @Donor Inputs source
    @Take({ source.retrySeconds }) String retryText
}
