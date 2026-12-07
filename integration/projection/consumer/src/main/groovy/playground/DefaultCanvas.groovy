// SPDX-License-Identifier: Apache-2.0
package playground

import example.DeliveryRoute
import example.EndpointSnapshot
import example.LiveEndpoint
import io.schelm.projection.Canvas
import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Role
import io.schelm.projection.Contribute
import io.schelm.projection.Project
import io.schelm.projection.Wrap

class TopicSettings {
    String name
    int partitions
    Map<String, Object> config = [:]
    String category
    String physicalName
    DeliveryRoute route
    LiveEndpoint standby

    LiveEndpoint getEndpoint() { route.endpoint }
}

class ClusterContext {
    String clusterName
}

@Canvas(from = { topic })
class TopicConfig {
    @Donor TopicSettings topic
    @Donor ClusterContext context

    @Role String name
    int partitions
    Map<String, Object> config
    @Project({ it.toUpperCase(Locale.ROOT) }) String category
    @Role(Role.Type.DERIVED) @From({ topic.physicalName }) String topicName
    @From({ context.clusterName }) String cluster
    @Project EndpointSnapshot standby
    @Wrap(members = ['host', 'describe']) private LiveEndpoint endpoint
    @Role(Role.Type.CONTRIBUTED) String summary
    @Role(Role.Type.UNMANAGED) String localNote = 'draft'
    @Role(Role.Type.UNMANAGED) final String authored = 'kept'
    private final String implementationNote = 'internal'

    @Contribute
    private void contributeSummary() {
        summary = name + ':' + partitions + ':' + cluster
    }
}

@Canvas
class ExplicitTopicConfig {
    @Donor TopicSettings topic
    @Role(Role.Type.UNMANAGED) final String annotationIsRedundantHere = 'literal'
    String ordinary = 'editable'
}
