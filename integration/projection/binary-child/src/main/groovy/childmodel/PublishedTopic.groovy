// SPDX-License-Identifier: Apache-2.0
package childmodel

import io.schelm.projection.Donor
import io.schelm.projection.Projection
import io.schelm.projection.ProjectionConstructor
import io.schelm.projection.Take

@Projection
class PublishedTopic {
    @Donor @RetentionControl.ClassRetained @RetentionControl.RuntimeRetained TopicDonor topic
    @Take({ topic.physicalName }) String name
}

class TopicDonor {
    String physicalName
}

class UnmarkedTopic {
    @RetentionControl.RuntimeRetained
    final TopicDonor topic

    UnmarkedTopic(TopicDonor topic) { this.topic = topic }
}

class AmbiguousTopic {
    @ProjectionConstructor
    AmbiguousTopic(TopicDonor topic) {}

    AmbiguousTopic(String name) {}
}

class PrivateTopic {
    @ProjectionConstructor
    private PrivateTopic(TopicDonor topic) {}
}
