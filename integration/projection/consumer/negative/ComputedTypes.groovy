// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Canvas

import java.time.Duration

@Canvas
class ComputedTypes {
    @Donor ComputedInputs app
    @From({ Duration.ofSeconds(app.retryDelaySeconds) }) String delay
    @From({ new BigInteger(app.portText) }) String port
    @From({ "${app.portText}:ready" }) String status
}
