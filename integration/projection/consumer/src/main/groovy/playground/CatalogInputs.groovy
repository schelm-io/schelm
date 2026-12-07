// SPDX-License-Identifier: Apache-2.0
package playground

import childmodel.KafkaEndpoint
import childmodel.TopicDonor
import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Project
import io.schelm.projection.Canvas

record CatalogKey(String logicalName) {}

class Catalog {
    List<Topic> topics = []
    List<TopicDonor> destinations = []
    Map<CatalogKey, TopicDonor> byKey = [:]
    KafkaEndpoint endpoint
    TopicDonor fallback
    int topicReads
    int mapReads

    List<Topic> getTopics() {
        topicReads++
        this.@topics
    }

    Map<CatalogKey, TopicDonor> getByKey() {
        mapReads++
        this.@byKey
    }
}

@Canvas
class MapCollisionView {
    @Donor Catalog source
    @From({ source.byKey }) @Project({ it.physicalName }) Map<CatalogKey, String> names
}
