// SPDX-License-Identifier: Apache-2.0
package playground

import example.DeliveryRoute
import example.LiveEndpoint

class DefaultCanvasProbe {
    static void verify() {
        def original = new LiveEndpoint(host: 'broker')
        def topic = new TopicSettings(name: 'events', partitions: 3, category: 'public',
            physicalName: 'events-v1', route: new DeliveryRoute(endpoint: original), standby: original)
        def context = new ClusterContext(clusterName: 'east')
        def canvas = new TopicConfig(topic, context)

        assert canvas.topic.is(topic) && canvas.context.is(context)
        assert canvas.name == 'events' && canvas.partitions == 3 && canvas.category == 'PUBLIC'
        assert canvas.topicName == 'events-v1' && canvas.cluster == 'east'
        assert canvas.config.is(topic.config)
        canvas.config.retries = 3
        assert topic.config.retries == 3
        assert canvas.summary == 'events:3:east' && canvas.standby.host == 'broker'
        assert canvas.localNote == 'draft' && canvas.authored == 'kept'
        canvas.localNote = 'edited'
        assert canvas.localNote == 'edited'
        assert TopicConfig.getDeclaredField('implementationNote')
        assert !TopicConfig.methods*.name.contains('setName')
        assert !TopicConfig.methods*.name.contains('setSummary')

        topic.route = new DeliveryRoute(endpoint: new LiveEndpoint(host: 'new'))
        assert canvas.host == 'new' && canvas.describe('dns:') == 'dns:new'
        assert canvas.standby.host == 'broker'

        def explicit = new ExplicitTopicConfig(topic)
        explicit.ordinary = 'written'
        assert explicit.ordinary == 'written' && explicit.annotationIsRedundantHere == 'literal'
    }
}
