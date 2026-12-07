// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import io.schelm.projection.*

@Projection
class NoDonor {
    String ordinary
}

@Projection
class IncompleteBinding {
    @Donor TopicDonor topic
    @Donor KafkaEndpoint kafka
    @Donor List<TopicDonor> topics
    @Project({ topic }) TopicPair implicit
    @Project({ [topic, kafka] }) PublishedRoute shortList
    @Project({ topics }) List<PublishedRoute> collection
    @Project({ [topic, *topics, topic] }) PublishedRoute spread
}
