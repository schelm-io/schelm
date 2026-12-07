// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class CollectionDonors {
    @Donor RouteInputs routes
    @Donor KafkaEndpoint kafka
    @Donor TopicDonor origin

    @Project(value = { routes.topics }, with = { [routes.selectedEndpoint(kafka), origin] })
    List<PublishedRoute> list

    @Project(value = { routes.topicSet }, with = { [kafka, origin] })
    Set<PublishedRoute> set

    @Project(value = { routes.topicMap }, with = { [kafka, origin] })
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
