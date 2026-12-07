// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class OperationScope {
    @Donor Catalog source
    String ordinary = 'outside'
    @From({ source.topics }) @Project({ ordinary }) List<String> projectionState
    @From({ source.topics.findAll { ordinary != '' } }) List<Topic> selectorState
}
