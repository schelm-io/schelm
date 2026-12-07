// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

@Canvas
class TargetShapeChild {
    @Donor ResolvedTopic topic
}

@Canvas
class ListTargetShapes {
    @Donor TopicCatalog input
    @From({ input.topics }) @Project List raw
    @From({ input.topics }) @Project List<? extends TargetShapeChild> wildcard
    @From({ input.topics }) @Project ArrayList<TargetShapeChild> concreteContainer
    @From({ input.topics }) @Project List<ResolvedTopic> ordinaryElement
}
