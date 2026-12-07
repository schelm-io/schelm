// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection
import io.schelm.projection.Take

@Projection
class InlineMapping {
    @Donor Inputs source
    @Take({ source.topics.collect { it.name } }) List<String> capturedNames
    @Project({ source.topics.collect { it.name } }) List<String> projectedNames
    @Take({ source.topics.findAll { it.selected } }) List<Topic> filtered
}
