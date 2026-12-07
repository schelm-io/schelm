// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class WrongChildDonor {
    @Donor Resolved resolved
    @Project({ resolved.database }) MessagingConfig messaging
}
