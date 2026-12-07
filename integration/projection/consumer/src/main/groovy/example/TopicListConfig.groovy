// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection
import io.schelm.projection.Take

@Projection
class TopicListConfig {
    @Donor TopicCatalog resolved
    @Project({ resolved.topics }) List<TopicConfig> topics
    @Take({ resolved.borrowedTopics }) List<ResolvedTopic> borrowedTopics
}

@Projection
class TopicConfig {
    @Donor ResolvedTopic topic
    @Take({ topic.physicalName }) String name
}
