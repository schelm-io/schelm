// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.PublishedTopic
import childmodel.TopicDonor
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class BinaryParent {
    @Donor PublishedInputs source
    @Project({ source.topic }) PublishedTopic single
    @Project({ source.topicList }) List<PublishedTopic> list
    @Project({ source.topicSet }) Set<PublishedTopic> set
    @Project({ source.topicMap }) Map<String, PublishedTopic> map
}

class PublishedInputs {
    TopicDonor topic
    List<TopicDonor> topicList
    Set<TopicDonor> topicSet
    Map<String, TopicDonor> topicMap
}
