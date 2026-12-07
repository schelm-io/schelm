// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class ValueProjectionMisuse {
    @Donor Inputs source
    @Project(value = { source.host }, each = { it }) String scalar
    @Project(value = { source.topics }, each = { it.name }) List<String> missingMode
    @Project(value = { source.topics }, values = true, with = { [] }) List<Topic> childContext
    @Project(value = { source.topics }, values = true, with = { [] }, each = { it }) List<Topic> bothMembers
}
