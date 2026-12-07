// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection
import io.schelm.projection.Take

@Projection
class TopicMapConfig {
    @Donor TopicMapCatalog resolved
    @Project({ resolved.topics }) Map<TopicKey, TopicConfig> topics
    @Take({ resolved.borrowedTopics }) Map<TopicKey, ResolvedTopic> borrowedTopics
}
