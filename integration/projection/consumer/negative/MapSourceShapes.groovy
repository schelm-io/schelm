// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

class GenericMaps<E> {
    Map raw
    Map<? extends TopicKey, ResolvedTopic> wildcardKey
    Map<TopicKey, E> unbound
    Map<TopicKey, List<ResolvedTopic>> nested
    LinkedHashMap<TopicKey, ResolvedTopic> concreteContainer
}

@Projection
class MapSourceChild {
    @Donor ResolvedTopic topic
}

@Projection
class MapSourceShapes<E> {
    @Donor GenericMaps<E> input
    @Project({ input.raw }) Map<TopicKey, MapSourceChild> raw
    @Project({ input.wildcardKey }) Map<TopicKey, MapSourceChild> wildcardKey
    @Project({ input.unbound }) Map<TopicKey, MapSourceChild> unbound
    @Project({ input.nested }) Map<TopicKey, MapSourceChild> nested
    @Project({ input.concreteContainer }) Map<TopicKey, MapSourceChild> concreteContainer
}
