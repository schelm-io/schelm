// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.From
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
    @From({ input.invalidKeys }) @Project Map<String, MapTopicChild> keys
    @From({ input.databases }) @Project Map<TopicKey, MapTopicChild> topics
    @From({ input.names }) @Project Map<TopicKey, MapNameChild> names
}
