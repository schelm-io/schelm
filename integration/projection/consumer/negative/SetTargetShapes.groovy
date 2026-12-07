// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

@Canvas
class SetTargetChild {
    @Donor ResolvedTopic topic
}

@Canvas
class SetTargetShapes {
    @Donor CollectionSources input
    @From({ input.plain }) @Project Set raw
    @From({ input.plain }) @Project Set<? extends SetTargetChild> wildcard
    @From({ input.sorted }) @Project SortedSet<SetTargetChild> sorted
    @From({ input.navigable }) @Project NavigableSet<SetTargetChild> navigable
    @From({ input.modes }) @Project EnumSet<TestMode> enumTarget
    @From({ input.plain }) @Project Collection<SetTargetChild> broad
    @From({ input.plain }) @Project Set<ResolvedTopic> ordinaryElement
}
