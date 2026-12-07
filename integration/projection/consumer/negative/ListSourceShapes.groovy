// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

class GenericLists<E> {
    List raw
    List<? extends ResolvedTopic> wildcard
    List<E> unbound
    List<List<ResolvedTopic>> nested
}

@Projection
class SourceShapeChild {
    @Donor ResolvedTopic topic
}

@Projection
class ListSourceShapes<E> {
    @Donor GenericLists<E> input
    @Project({ input.raw }) List<SourceShapeChild> raw
    @Project({ input.wildcard }) List<SourceShapeChild> wildcard
    @Project({ input.unbound }) List<SourceShapeChild> unbound
    @Project({ input.nested }) List<SourceShapeChild> nested
}
