// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas
import io.schelm.projection.From

@Canvas
class TopicListConfig {
    @Donor TopicCatalog resolved
    @From({ resolved.topics }) @Project List<TopicConfig> topics
    @From({ resolved.borrowedTopics }) List<ResolvedTopic> borrowedTopics
}

@Canvas
class TopicConfig {
    @Donor ResolvedTopic topic
    @From({ topic.physicalName }) String name
}
