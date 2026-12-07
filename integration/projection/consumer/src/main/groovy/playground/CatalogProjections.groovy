// SPDX-License-Identifier: Apache-2.0
package playground

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.PublishedTopic
import childmodel.TopicDonor
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.ProjectValues
import io.schelm.projection.Projection
import io.schelm.projection.Take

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

@Projection
class MemberCatalog {
    @Donor Catalog source
    @Take({ source.topics }) List<Topic> borrowed
    @Project(value = { source.topics.findAll { it.selected } }, values = true) List<Topic> selected
    @Project(value = { source.topics }, values = true, each = { it.name }) List<String> names
    @Project(value = { source.topics.findAll { it.selected } }, values = true, each = { it.name }) List<String> selectedNames
    @Project(value = { source.destinations }, with = { [source.endpoint, source.fallback] }) List<PublishedRoute> routes
    @Project({ source.byKey }) Map<CatalogKey, PublishedTopic> topicsByKey
    @Project(value = { source.byKey }, values = true) Map<CatalogKey, TopicDonor> copiedByKey
    @Project(value = { source.byKey }, values = true, each = { it.physicalName }) Map<CatalogKey, String> namesByKey
}

@Projection
class AnnotatedCatalog {
    @Donor Catalog source
    @Take({ source.topics }) List<Topic> borrowed
    @ProjectValues({ source.topics.findAll { it.selected } }) List<Topic> selected
    @ProjectValues(value = { source.topics }, each = { it.name }) List<String> names
    @ProjectValues(value = { source.topics.findAll { it.selected } }, each = { it.name }) List<String> selectedNames
    @Project(value = { source.destinations }, with = { [source.endpoint, source.fallback] }) List<PublishedRoute> routes
    @Project({ source.byKey }) Map<CatalogKey, PublishedTopic> topicsByKey
    @ProjectValues({ source.byKey }) Map<CatalogKey, TopicDonor> copiedByKey
    @ProjectValues(value = { source.byKey }, each = { it.physicalName }) Map<CatalogKey, String> namesByKey
}

@Projection
class MapCollisionView {
    @Donor Catalog source
    @ProjectValues(value = { source.byKey }, each = { it.physicalName }) Map<CatalogKey, String> names
}
