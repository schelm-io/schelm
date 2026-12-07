// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

class GenericMaps<E> {
    Map raw
    Map<? extends TopicKey, ResolvedTopic> wildcardKey
    Map<TopicKey, E> unbound
    Map<TopicKey, List<ResolvedTopic>> nested
    LinkedHashMap<TopicKey, ResolvedTopic> concreteContainer
}

@Canvas
class MapSourceChild {
    @Donor ResolvedTopic topic
}

@Canvas
class MapSourceShapes<E> {
    @Donor GenericMaps<E> input
    @From({ input.raw }) @Project Map<TopicKey, MapSourceChild> raw
    @From({ input.wildcardKey }) @Project Map<TopicKey, MapSourceChild> wildcardKey
    @From({ input.unbound }) @Project Map<TopicKey, MapSourceChild> unbound
    @From({ input.nested }) @Project Map<TopicKey, MapSourceChild> nested
    @From({ input.concreteContainer }) @Project Map<TopicKey, MapSourceChild> concreteContainer
}
