// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

class IncompatibleCollectionInputs {
    SortedSet<GString> names
    NavigableSet<Database> databases
    SortedMap<GString, ResolvedTopic> keys
    NavigableMap<TopicKey, Database> values
    EnumSet<TestMode> modes
}

@Projection
class StrictStringSetChild {
    @Donor String name
}

@Projection
class StrictTopicSetChild {
    @Donor ResolvedTopic topic
}

@Projection
class SetElementTypes {
    @Donor IncompatibleCollectionInputs input
    @Project({ input.names }) Set<StrictStringSetChild> names
    @Project({ input.databases }) Set<StrictTopicSetChild> databases
    @Project({ input.keys }) Map<String, StrictTopicSetChild> keys
    @Project({ input.values }) Map<TopicKey, StrictTopicSetChild> values
    @Project({ input.modes }) Set<StrictTopicSetChild> modes
}
