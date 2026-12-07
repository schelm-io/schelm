// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

class GenericLists<E> {
    List raw
    List<? extends ResolvedTopic> wildcard
    List<E> unbound
    List<List<ResolvedTopic>> nested
}

@Canvas
class SourceShapeChild {
    @Donor ResolvedTopic topic
}

@Canvas
class ListSourceShapes<E> {
    @Donor GenericLists<E> input
    @From({ input.raw }) @Project List<SourceShapeChild> raw
    @From({ input.wildcard }) @Project List<SourceShapeChild> wildcard
    @From({ input.unbound }) @Project List<SourceShapeChild> unbound
    @From({ input.nested }) @Project List<SourceShapeChild> nested
}
