// SPDX-License-Identifier: Apache-2.0
package playground

import childmodel.KafkaEndpoint
import childmodel.TopicDonor
import example.DeliveryModel
import example.DeliveryRoute
import example.LiveEndpoint

class OperationViewsProbe {
    static void verify() {
        operations()
        livePath()
        println 'From, Project operation and Wrap comparison passed.'
    }

    private static void operations() {
        def events = new Topic(name: 'events', selected: true)
        def internal = new Topic(name: 'internal')
        List<Topic> topics = [events, internal, events]
        def endpoint = new KafkaEndpoint(host: 'broker')
        def target = new TopicDonor(physicalName: 'events-v1')
        def fallback = new TopicDonor(physicalName: 'fallback')
        def secondKey = new CatalogKey('second')
        def firstKey = new CatalogKey('first')
        Map<CatalogKey, TopicDonor> byKey = [(secondKey): target, (firstKey): target]
        def catalog = new Catalog(endpoint: endpoint, topics: topics, destinations: [target, target],
            fallback: fallback, byKey: byKey)

        def view = new OperationCatalog(catalog)
        assert catalog.topicReads == 4 && catalog.mapReads == 1
        assert view.broker == 'broker' && view.brokerLabel == 'BROKER'
        assert view.endpointReference.is(endpoint) && view.borrowed.is(topics)
        assert !view.selected.is(topics)
        assert view.selected[0].is(events) && view.selected[1].is(events)
        assert view.qualifiedNames == ['events:broker', 'events:broker']
        assert events.nameReads == 2 && internal.nameReads == 0
        assert view.topicCount == 3
        assert view.routes.size() == 2 && !view.routes[0].is(view.routes[1])
        view.routes.each { route ->
            assert route.destination.is(target) && route.origin.is(fallback) && route.kafka.is(endpoint)
        }
        assert view.namesByKey.keySet().toList()[0].is(secondKey)
        assert view.namesByKey.keySet().toList()[1].is(firstKey)
        assert view.namesByKey.values().toList() == ['events-v1', 'events-v1']

        view.selected.clear()
        assert topics.size() == 3
        view.borrowed.clear()
        assert topics.empty
        endpoint.host = 'replacement'
        target.physicalName = 'events-v2'
        assert view.endpointReference.host == 'replacement' && view.broker == 'broker'
        assert view.topicCount == 3 && view.namesByKey[firstKey] == 'events-v1'
        [view.qualifiedNames, view.routes, view.namesByKey].each { membership ->
            try {
                membership.clear()
                assert false: 'expected unmodifiable membership'
            } catch (UnsupportedOperationException expected) {}
        }
    }

    private static void livePath() {
        def initial = new LiveEndpoint(host: 'initial')
        def donor = new DeliveryModel(route: new DeliveryRoute(endpoint: initial))
        def view = new LiveOperationView(donor)
        assert view.captured.is(initial) && view.snapshot.endpoint.is(initial)
        initial.host = 'edited'
        donor.route = new DeliveryRoute(endpoint: new LiveEndpoint(host: 'replacement'))
        assert view.host == 'replacement' && view.describe('url:') == 'url:replacement'
        assert view.captured.host == 'edited' && view.snapshot.host == 'initial'
        assert !view.class.methods*.name.contains('setHost')
        assert !view.class.declaredFields*.name.contains('live')
    }
}
