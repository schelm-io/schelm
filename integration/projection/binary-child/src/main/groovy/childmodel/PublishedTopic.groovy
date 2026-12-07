// SPDX-License-Identifier: Apache-2.0
package childmodel

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.CanvasConstructor
import io.schelm.projection.Contribute
import io.schelm.projection.From
import io.schelm.projection.Role

@Canvas
class PublishedTopic {
    @Donor @RetentionControl.ClassRetained @RetentionControl.RuntimeRetained TopicDonor topic
    @Role @From({ topic.physicalName }) String name
    @Role(Role.Type.CONTRIBUTED) String label
    @Role(Role.Type.UNMANAGED) String note = 'binary'

    @Contribute
    private void contributeLabel() {
        label = name + ':child'
    }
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
