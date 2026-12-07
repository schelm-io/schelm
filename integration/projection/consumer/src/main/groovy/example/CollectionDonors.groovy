// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

@Canvas
class CollectionDonors {
    @Donor RouteInputs routes
    @Donor KafkaEndpoint kafka
    @Donor TopicDonor origin

    @From({ routes.topics }) @Project(with = { [routes.selectedEndpoint(kafka), origin] })
    List<PublishedRoute> list

    @From({ routes.topicSet }) @Project(with = { [kafka, origin] })
    Set<PublishedRoute> set

    @From({ routes.topicMap }) @Project(with = { [kafka, origin] })
    Map<String, PublishedRoute> map
}

class RouteInputs {
    List<TopicDonor> topics
    Set<TopicDonor> topicSet
    Map<String, TopicDonor> topicMap
    int selected

    KafkaEndpoint selectedEndpoint(KafkaEndpoint kafka) {
        selected++
        kafka
    }
}
