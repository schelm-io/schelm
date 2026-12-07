// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import io.schelm.projection.*

@Canvas
class NoDonor {
    String ordinary
}

@Canvas
class IncompleteBinding {
    @Donor TopicDonor topic
    @Donor KafkaEndpoint kafka
    @Donor List<TopicDonor> topics
    @From({ topic }) @Project TopicPair implicit
    @From({ [topic, kafka] }) @Project PublishedRoute shortList
    @From({ topics }) @Project List<PublishedRoute> collection
    @From({ [topic, *topics, topic] }) @Project PublishedRoute spread
}
