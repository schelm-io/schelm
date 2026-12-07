// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

class ChildInput {
    GString name
}

@Canvas
class StringChild {
    @Donor String name
}

@Canvas
class CoercedChildDonor {
    @Donor ChildInput input
    @From({ input.name }) @Project StringChild child
}
