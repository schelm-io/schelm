// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class TargetShapeChild {
    @Donor ResolvedTopic topic
}

@Projection
class ListTargetShapes {
    @Donor TopicCatalog input
    @Project({ input.topics }) List raw
    @Project({ input.topics }) List<? extends TargetShapeChild> wildcard
    @Project({ input.topics }) ArrayList<TargetShapeChild> concreteContainer
    @Project({ input.topics }) List<ResolvedTopic> ordinaryElement
}
