// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

class IncompatibleCollectionInputs {
    SortedSet<GString> names
    NavigableSet<Database> databases
    SortedMap<GString, ResolvedTopic> keys
    NavigableMap<TopicKey, Database> values
    EnumSet<TestMode> modes
}

@Canvas
class StrictStringSetChild {
    @Donor String name
}

@Canvas
class StrictTopicSetChild {
    @Donor ResolvedTopic topic
}

@Canvas
class SetElementTypes {
    @Donor IncompatibleCollectionInputs input
    @From({ input.names }) @Project Set<StrictStringSetChild> names
    @From({ input.databases }) @Project Set<StrictTopicSetChild> databases
    @From({ input.keys }) @Project Map<String, StrictTopicSetChild> keys
    @From({ input.values }) @Project Map<TopicKey, StrictTopicSetChild> values
    @From({ input.modes }) @Project Set<StrictTopicSetChild> modes
}
