// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection
import io.schelm.projection.Take

@Projection
class InlineProjection {
    @Donor Inputs source
    @Take({ source.topics }) List<Topic> borrowed
    @Project(value = { source.topics }, each = { it.name }) List<String> names
    @Project(value = { source.topics.findAll { it.selected } }, each = { it }) List<Topic> filtered
    @Project(value = { source.topics.findAll { it.selected } }, each = { it.name }) List<String> selectedNames
    @Project(value = { source.topics }, each = { Topic topic ->
        String localName = topic.name
        localName + ':' + source.host
    })
    List<String> qualifiedNames
}
