// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

class GenericSets<E> {
    Set raw
    SortedSet<? extends ResolvedTopic> wildcard
    NavigableSet<E> unbound
    LinkedHashSet<ResolvedTopic> concreteContainer
    Set<List<ResolvedTopic>> nested
    EnumSet erasedModes
}

@Canvas
class SetSourceChild {
    @Donor ResolvedTopic topic
}

@Canvas
class SetSourceShapes<E> {
    @Donor GenericSets<E> input
    @From({ input.raw }) @Project Set<SetSourceChild> raw
    @From({ input.wildcard }) @Project Set<SetSourceChild> wildcard
    @From({ input.unbound }) @Project Set<SetSourceChild> unbound
    @From({ input.concreteContainer }) @Project Set<SetSourceChild> concreteContainer
    @From({ input.nested }) @Project Set<SetSourceChild> nested
    @From({ input.erasedModes }) @Project Set<SetSourceChild> erasedModes
}
