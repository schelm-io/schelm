// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection
import io.schelm.projection.Take

@Projection
class GuardedEachScope {
    @Donor Inputs source
    @Take({ source.host }) String managed
    String ordinary = 'ordinary'

    @Project(value = { source.topics }, each = { ordinary }) List<String> bareOrdinary
    @Project(value = { source.topics }, each = { managed }) List<String> bareManaged
    @Project(value = { source.topics }, each = { this.ordinary }) List<String> propertyOrdinary
    @Project(value = { source.topics }, each = { this.managed }) List<String> propertyManaged
    @Project(value = { source.topics }, each = { this.@ordinary }) List<String> attributeOrdinary
    @Project(value = { source.topics }, each = { this.@managed }) List<String> attributeManaged
    @Project(value = { source.topics.findAll { ordinary != '' } }, each = { it.name }) List<String> guardedFilter
}
