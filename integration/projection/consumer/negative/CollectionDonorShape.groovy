// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import io.schelm.projection.*

@Canvas
class CollectionDonorShape {
    @Donor RouteInputs routes
    @Donor KafkaEndpoint kafka
    @Donor TopicDonor origin

    @From({ routes.topics }) @Project(with = { [kafka] }) List<PublishedRoute> shortList
    @From({ routes.topics }) @Project(with = { [*routes.topics, origin] }) List<PublishedRoute> spread
    @From({ origin }) @Project(with = { [kafka, origin] }) PublishedRoute scalar
}
