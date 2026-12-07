// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

class MapInputs {
    Map<GString, ResolvedTopic> invalidKeys
    Map<TopicKey, Database> databases
    Map<TopicKey, GString> names
}

@Canvas
class MapTopicChild {
    @Donor ResolvedTopic topic
}

@Canvas
class MapNameChild {
    @Donor String name
}

@Canvas
class MapEntryTypes {
    @Donor MapInputs input
    @Project({ input.invalidKeys }) Map<String, MapTopicChild> keys
    @Project({ input.databases }) Map<TopicKey, MapTopicChild> topics
    @Project({ input.names }) Map<TopicKey, MapNameChild> names
}
