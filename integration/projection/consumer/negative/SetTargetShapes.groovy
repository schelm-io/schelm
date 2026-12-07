// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class SetTargetChild {
    @Donor ResolvedTopic topic
}

@Projection
class SetTargetShapes {
    @Donor CollectionSources input
    @Project({ input.plain }) Set raw
    @Project({ input.plain }) Set<? extends SetTargetChild> wildcard
    @Project({ input.sorted }) SortedSet<SetTargetChild> sorted
    @Project({ input.navigable }) NavigableSet<SetTargetChild> navigable
    @Project({ input.modes }) EnumSet<TestMode> enumTarget
    @Project({ input.plain }) Collection<SetTargetChild> broad
    @Project({ input.plain }) Set<ResolvedTopic> ordinaryElement
}
