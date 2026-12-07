// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

class GenericSets<E> {
    Set raw
    SortedSet<? extends ResolvedTopic> wildcard
    NavigableSet<E> unbound
    LinkedHashSet<ResolvedTopic> concreteContainer
    Set<List<ResolvedTopic>> nested
    EnumSet erasedModes
}

@Projection
class SetSourceChild {
    @Donor ResolvedTopic topic
}

@Projection
class SetSourceShapes<E> {
    @Donor GenericSets<E> input
    @Project({ input.raw }) Set<SetSourceChild> raw
    @Project({ input.wildcard }) Set<SetSourceChild> wildcard
    @Project({ input.unbound }) Set<SetSourceChild> unbound
    @Project({ input.concreteContainer }) Set<SetSourceChild> concreteContainer
    @Project({ input.nested }) Set<SetSourceChild> nested
    @Project({ input.erasedModes }) Set<SetSourceChild> erasedModes
}
