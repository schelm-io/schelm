// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Canvas
import io.schelm.projection.Donor

@Canvas(from = { topic })
class MissingDefaultMember {
    @Donor TopicSettings topic
    @Donor ClusterContext context
    String clusterName
}

@Canvas(from = { topic.route })
class NonDonorDefault {
    @Donor TopicSettings topic
    String name
}
