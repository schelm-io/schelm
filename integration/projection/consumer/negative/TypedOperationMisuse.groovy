// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.*

@Canvas
class TypedOperationMisuse {
    @Donor TypedTopicSources source
    @From({ source.topics }) @Project({ Object input -> input.toString() }) List<String> ambiguous
    @From({ source.groups }) @Project({ List group -> group.toString() }) List<String> ambiguousNested
    @From({ source.topics }) @Project({ -> 'none' }) List<String> noParameter
    @From({ source.topics }) @Project({ Topic a, Topic b -> a.name }) List<String> invalidArity
    @From({ source.indexed }) @Project({ Integer key, Topic topic -> topic.name }) Map<String, String> wrongKey
    @From({ source.indexed }) @Project({ Map.Entry<Integer, Topic> entry -> entry.value.name }) Map<String, String> wrongEntry
}
