// SPDX-License-Identifier: Apache-2.0
package childmodel

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.CanvasConstructor
import io.schelm.projection.Take

@Canvas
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
    @CanvasConstructor
    AmbiguousTopic(TopicDonor topic) {}

    AmbiguousTopic(String name) {}
}

class PrivateTopic {
    @CanvasConstructor
    private PrivateTopic(TopicDonor topic) {}
}
