// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas
import io.schelm.projection.From

@Canvas
class ProjectClosureScope {
    @Donor Inputs source
    @From({ source.host }) String managed
    String ordinary = 'ordinary'

    @From({ source.topics }) @Project({ ordinary }) List<String> bareOrdinary
    @From({ source.topics }) @Project({ managed }) List<String> bareManaged
    @From({ source.topics }) @Project({ this.ordinary }) List<String> propertyOrdinary
    @From({ source.topics }) @Project({ this.managed }) List<String> propertyManaged
    @From({ source.topics }) @Project({ this.@ordinary }) List<String> attributeOrdinary
    @From({ source.topics }) @Project({ this.@managed }) List<String> attributeManaged
    @From({ source.topics.findAll { ordinary != '' } }) @Project({ it.name }) List<String> guardedFilter
}
