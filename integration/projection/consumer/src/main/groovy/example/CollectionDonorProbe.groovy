// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor

class CollectionDonorProbe {
    static void verify() {
        def first = new TopicDonor(physicalName: 'first')
        def second = new TopicDonor(physicalName: 'second')
        def origin = new TopicDonor(physicalName: 'origin')
        def kafka = new KafkaEndpoint(host: 'broker')
        def key = new String('second')
        def inputs = new RouteInputs(topics: [second, first, second], topicSet: [second, first] as Set,
                topicMap: [(key): second, first: first])
        def result = new CollectionDonors(inputs, kafka, origin)
        assert inputs.selected == 1
        assert result.list*.address == inputs.topics.collect { new PublishedRoute(it, kafka, origin).address }
        assert result.list.get(0).destination.is(second) && result.list.get(1).destination.is(first)
        assert result.list.get(2).destination.is(second) && !result.list.get(0).is(result.list.get(2))
        assert result.set*.destination == [second, first]
        assert result.map.keySet().toList() == [key, 'first']
        assert result.map.keySet().iterator().next().is(key)
        assert result.map.get(key).destination.is(second)
        (result.list + result.set.toList() + result.map.values()).each {
            assert it.origin.is(origin) && it.kafka.is(kafka) && it.class.is(PublishedRoute)
        }
        [result.list, result.set, result.map].each { container ->
            TopicListProbe.expectUnmodifiable { container.clear() }
        }
        inputs.topics.clear()
        inputs.topicSet.clear()
        inputs.topicMap.clear()
        assert result.list.size() == 3 && result.set.size() == 2 && result.map.size() == 2
        def empty = new CollectionDonors(inputs, kafka, origin)
        assert inputs.selected == 2
        assert empty.list.isEmpty() && empty.set.isEmpty() && empty.map.isEmpty()
    }
}
