// SPDX-License-Identifier: Apache-2.0
package playground

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import example.DeliveryModel
import example.EndpointSnapshot
import example.LiveEndpoint
import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Project
import io.schelm.projection.Canvas
import io.schelm.projection.Wrap

@Canvas
class OperationCatalog {
    @Donor Catalog source
    @From({ source.endpoint.host }) String broker
    @From({ source.endpoint }) KafkaEndpoint endpointReference
    @From({ source.topics }) List<Topic> borrowed
    @From({ source.endpoint.host }) @Project({ it.toUpperCase(Locale.ROOT) }) String brokerLabel
    @From({ source.topics.findAll { it.selected } }) List<Topic> selected
    @From({ source.topics.findAll { it.selected } })
    @Project({ Topic topic ->
        String name = topic.name
        name + ':' + source.endpoint.host
    })
    List<String> qualifiedNames
    @From({ source.destinations })
    @Project(with = { [source.endpoint, source.fallback] })
    List<PublishedRoute> routes
    @From({ source.byKey }) @Project({ it.physicalName }) Map<CatalogKey, String> namesByKey
    @From({ source.topics }) @Project(value = { it.size() }, wholeCollection = true) int topicCount
}

@Canvas
class LiveOperationView {
    @Donor DeliveryModel source
    @From({ source.route.endpoint }) LiveEndpoint captured
    @From({ source.route.endpoint }) @Project EndpointSnapshot snapshot
    @From({ source.route.endpoint }) @Wrap(members = ['host', 'describe'])
    private LiveEndpoint live
}
