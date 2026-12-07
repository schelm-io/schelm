// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

class ChildInput {
    GString name
}

@Projection
class StringChild {
    @Donor String name
}

@Projection
class CoercedChildDonor {
    @Donor ChildInput input
    @Project({ input.name }) StringChild child
}
