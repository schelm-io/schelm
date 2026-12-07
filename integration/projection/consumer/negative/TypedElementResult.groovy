// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.*

@Canvas
class TypedElementResult {
    @Donor TypedTopicSources source
    @From({ source.topics }) @Project({ Topic topic -> "${topic.name}" }) List<String> coercedElement
}
