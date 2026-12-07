// SPDX-License-Identifier: Apache-2.0
package playground

import childmodel.KafkaEndpoint
import childmodel.TopicDonor

class CatalogProjectionProbe {
    static void verify() {
        [MemberCatalog, AnnotatedCatalog].each { Class type ->
            def first = new Topic(name: 'events', selected: true)
            def second = new Topic(name: 'internal')
            List<Topic> topics = [first, second, first]
            def destination = new TopicDonor(physicalName: 'events-v1')
            def fallback = new TopicDonor(physicalName: 'fallback')
            def endpoint = new KafkaEndpoint(host: 'broker')
            def alpha = new CatalogKey('alpha')
            def beta = new CatalogKey('beta')
            Map<CatalogKey, TopicDonor> byKey = [(beta): destination, (alpha): destination]
            def source = new Catalog(topics: topics, destinations: [destination, destination],
                byKey: byKey, endpoint: endpoint, fallback: fallback)
            def view = type.newInstance(source)

            assert source.topicReads == 4 && source.mapReads == 3
            assert first.nameReads == 4 && second.nameReads == 1
            assert view.source.is(source) && view.borrowed.is(topics)
            assert view.selected[0].is(first) && view.selected[1].is(first)
            assert view.names == ['events', 'internal', 'events']
            assert view.selectedNames == ['events', 'events']
            assert view.routes.size() == 2 && !view.routes[0].is(view.routes[1])
            view.routes.each { route ->
                assert route.destination.is(destination) && route.origin.is(fallback) && route.kafka.is(endpoint)
            }
            assert view.topicsByKey[beta].topic.is(destination)
            assert !view.topicsByKey[beta].is(view.topicsByKey[alpha])
            assert view.copiedByKey[beta].is(destination) && view.copiedByKey[alpha].is(destination)
            assert view.namesByKey.values().toList() == ['events-v1', 'events-v1']
            [view.topicsByKey, view.copiedByKey, view.namesByKey].each { result ->
                assert result.keySet().toList()[0].is(beta) && result.keySet().toList()[1].is(alpha)
            }
            [view.selected, view.names, view.selectedNames, view.routes,
             view.topicsByKey, view.copiedByKey, view.namesByKey].each { result ->
                try {
                    result.clear()
                    assert false: 'expected unmodifiable membership'
                } catch (UnsupportedOperationException expected) {}
            }
            topics.clear()
            byKey.clear()
            first.name = 'renamed'
            destination.physicalName = 'events-v2'
            assert view.borrowed.empty && view.selected[0].name == 'renamed' && view.names[0] == 'events'
            assert view.copiedByKey[alpha].physicalName == 'events-v2' && view.namesByKey[alpha] == 'events-v1'

            def empty = type.newInstance(new Catalog())
            assert empty.selected.empty && empty.copiedByKey.isEmpty() && empty.namesByKey.isEmpty()
        }
        verifyKeyCollision()
        println 'Value snapshots, Map mapping and marked-child construction comparisons passed.'
    }

    private static void verifyKeyCollision() {
        Map<CatalogKey, TopicDonor> duplicate = new IdentityHashMap<>()
        duplicate[new CatalogKey('equal')] = new TopicDonor()
        duplicate[new CatalogKey('equal')] = new TopicDonor()
        assert duplicate.size() == 2
        try {
            new MapCollisionView(new Catalog(byKey: duplicate))
            assert false: 'expected equal-key collision even when mapped values are null'
        } catch (IllegalArgumentException expected) {
            assert expected.message.contains('key collision at entry 1')
        }
    }
}
