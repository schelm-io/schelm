// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.*

@Canvas
class TypedOperationResult {
    @Donor TypedTopicSources source
    @From({ source.topics }) @Project({ List<Topic> topics -> topics.size() }) String wrongWhole
    @From({ source.topics }) @Project({ Topic topic -> "${topic.name}" }) List<String> coercedElement
}
