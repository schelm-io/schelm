// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas
import io.schelm.projection.From

@Canvas
class TopicMapConfig {
    @Donor TopicMapCatalog resolved
    @From({ resolved.topics }) @Project Map<TopicKey, TopicConfig> topics
    @From({ resolved.borrowedTopics }) Map<TopicKey, ResolvedTopic> borrowedTopics
}
