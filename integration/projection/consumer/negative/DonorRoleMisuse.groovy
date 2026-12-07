// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.*
import static io.schelm.projection.Role.Type.*

@Canvas
class DonorRoleMisuse {
    @Donor @Role(DERIVED) TopicSettings topic
    @Donor @Role(UNMANAGED) ClusterContext context
    @Donor @Role(CONTRIBUTED) Inputs inputs
}
