// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.PublishedTopic
import childmodel.TopicDonor
import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

@Canvas
class BinaryParent {
    @Donor PublishedInputs source
    @From({ source.topic }) @Project PublishedTopic single
    @From({ source.topicList }) @Project List<PublishedTopic> list
    @From({ source.topicSet }) @Project Set<PublishedTopic> set
    @From({ source.topicMap }) @Project Map<String, PublishedTopic> map
}

class PublishedInputs {
    TopicDonor topic
    List<TopicDonor> topicList
    Set<TopicDonor> topicSet
    Map<String, TopicDonor> topicMap
}
