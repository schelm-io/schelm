// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Take
import io.schelm.projection.Projection

import java.time.Duration

@Projection
class ComputedTypes {
    @Donor ComputedInputs app
    @Take({ Duration.ofSeconds(app.retryDelaySeconds) }) String delay
    @Take({ new BigInteger(app.portText) }) String port
    @Take({ "${app.portText}:ready" }) String status
}
