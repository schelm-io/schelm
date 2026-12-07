// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.AmbiguousTopic
import childmodel.PrivateTopic
import childmodel.UnmarkedTopic
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class BinaryMissingMarker {
    @Donor PublishedInputs source
    @Project({ source.topic }) UnmarkedTopic single
    @Project({ source.topicList }) List<UnmarkedTopic> list
    @Project({ source.topicSet }) Set<UnmarkedTopic> set
    @Project({ source.topicMap }) Map<String, UnmarkedTopic> map
    @Project({ source.topic }) AmbiguousTopic ambiguous
    @Project({ source.topic }) PrivateTopic inaccessible
}
