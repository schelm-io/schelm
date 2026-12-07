// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

@Canvas
class MapTargetChild {
    @Donor ResolvedTopic topic
}

@Canvas
class MapTargetShapes {
    @Donor TopicMapCatalog input
    @From({ input.topics }) @Project Map raw
    @From({ input.topics }) @Project Map<? extends TopicKey, MapTargetChild> wildcardKey
    @From({ input.topics }) @Project Map<TopicKey, ? extends MapTargetChild> wildcardValue
    @From({ input.topics }) @Project LinkedHashMap<TopicKey, MapTargetChild> concreteContainer
    @From({ input.topics }) @Project Map<TopicKey, ResolvedTopic> ordinaryValue
    @From({ input.topics }) @Project SortedMap<TopicKey, MapTargetChild> sorted
    @From({ input.topics }) @Project NavigableMap<TopicKey, MapTargetChild> navigable
}
