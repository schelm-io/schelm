// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Canvas
import io.schelm.projection.Donor

@Canvas
class DirectDonorSyntax {
    @Donor(unknown = true) Resolved malformed
    @Donor @Donor Resolved duplicate
}
