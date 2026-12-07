// SPDX-License-Identifier: Apache-2.0
package example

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
    @Project({ input.raw }) List<SourceShapeChild> raw
    @Project({ input.wildcard }) List<SourceShapeChild> wildcard
    @Project({ input.unbound }) List<SourceShapeChild> unbound
    @Project({ input.nested }) List<SourceShapeChild> nested
}
