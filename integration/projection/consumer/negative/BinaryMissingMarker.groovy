// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.AmbiguousTopic
import childmodel.PrivateTopic
import childmodel.UnmarkedTopic
import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

@Canvas
class BinaryMissingMarker {
    @Donor PublishedInputs source
    @From({ source.topic }) @Project UnmarkedTopic single
    @From({ source.topicList }) @Project List<UnmarkedTopic> list
    @From({ source.topicSet }) @Project Set<UnmarkedTopic> set
    @From({ source.topicMap }) @Project Map<String, UnmarkedTopic> map
    @From({ source.topic }) @Project AmbiguousTopic ambiguous
    @From({ source.topic }) @Project PrivateTopic inaccessible
}
