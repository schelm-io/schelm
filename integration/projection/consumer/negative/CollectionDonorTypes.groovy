// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import io.schelm.projection.*

@Projection
class NamedTopic {
    @Donor TopicDonor topic
    @Donor String label
}

@Projection
class CollectionDonorTypes {
    @Donor RouteInputs routes
    @Donor KafkaEndpoint kafka
    @Donor TopicDonor origin
    @Donor List<Database> databases

    @Project(value = { routes.topics }, with = { [origin, kafka] }) List<PublishedRoute> reversed
    @Project(value = { routes.topics }, with = { ["${origin.physicalName}"] }) List<NamedTopic> coercion
    @Project(value = { databases }, with = { [kafka, origin] }) List<PublishedRoute> wrongElement
}
