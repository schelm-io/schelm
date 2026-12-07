// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.From

@Canvas
class ScalarCoercion {
    @Donor Inputs source
    @From({ source.retrySeconds }) String retryText
}
