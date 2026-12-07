// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import io.schelm.projection.*

@Canvas
class NamedTopic {
    @Donor TopicDonor topic
    @Donor String label
}

@Canvas
class CollectionDonorTypes {
    @Donor RouteInputs routes
    @Donor KafkaEndpoint kafka
    @Donor TopicDonor origin
    @Donor List<Database> databases

    @From({ routes.topics }) @Project(with = { [origin, kafka] }) List<PublishedRoute> reversed
    @From({ routes.topics }) @Project(with = { ["${origin.physicalName}"] }) List<NamedTopic> coercion
    @From({ databases }) @Project(with = { [kafka, origin] }) List<PublishedRoute> wrongElement
}
