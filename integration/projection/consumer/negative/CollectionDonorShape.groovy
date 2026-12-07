// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import io.schelm.projection.*

@Projection
class CollectionDonorShape {
    @Donor RouteInputs routes
    @Donor KafkaEndpoint kafka
    @Donor TopicDonor origin

    @Project(value = { routes.topics }, with = { [kafka] }) List<PublishedRoute> shortList
    @Project(value = { routes.topics }, with = { [*routes.topics, origin] }) List<PublishedRoute> spread
    @Project(value = { origin }, with = { [kafka, origin] }) PublishedRoute scalar
}
