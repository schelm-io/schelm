// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class MapTargetChild {
    @Donor ResolvedTopic topic
}

@Projection
class MapTargetShapes {
    @Donor TopicMapCatalog input
    @Project({ input.topics }) Map raw
    @Project({ input.topics }) Map<? extends TopicKey, MapTargetChild> wildcardKey
    @Project({ input.topics }) Map<TopicKey, ? extends MapTargetChild> wildcardValue
    @Project({ input.topics }) LinkedHashMap<TopicKey, MapTargetChild> concreteContainer
    @Project({ input.topics }) Map<TopicKey, ResolvedTopic> ordinaryValue
    @Project({ input.topics }) SortedMap<TopicKey, MapTargetChild> sorted
    @Project({ input.topics }) NavigableMap<TopicKey, MapTargetChild> navigable
}
