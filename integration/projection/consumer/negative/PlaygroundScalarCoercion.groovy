// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Projection
import io.schelm.projection.Take

@Projection
class ScalarCoercion {
    @Donor Inputs source
    @Take({ source.retrySeconds }) String retryText
}
