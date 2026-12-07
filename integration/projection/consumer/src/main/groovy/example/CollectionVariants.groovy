// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.EqualsAndHashCode
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection
import io.schelm.projection.Take

@Projection
class CollectionVariants {
    @Donor CollectionSources source
    @Project({ source.plain }) Set<TopicConfig> plain
    @Project({ source.sorted }) Set<TopicConfig> sorted
    @Project({ source.navigable }) Set<TopicConfig> navigable
    @Project({ source.modes }) Set<ModeConfig> modes
    @Project({ source.sortedEntries }) Map<TopicKey, TopicConfig> sortedEntries
    @Project({ source.navigableEntries }) Map<TopicKey, TopicConfig> navigableEntries

    @Take({ source.plain }) Set<ResolvedTopic> borrowedPlain
    @Take({ source.sorted }) SortedSet<ResolvedTopic> borrowedSorted
    @Take({ source.navigable }) NavigableSet<ResolvedTopic> borrowedNavigable
    @Take({ source.modes }) EnumSet<TestMode> borrowedModes
    @Take({ source.sortedEntries }) SortedMap<TopicKey, ResolvedTopic> borrowedSortedEntries
    @Take({ source.navigableEntries }) NavigableMap<TopicKey, ResolvedTopic> borrowedNavigableEntries
}

@Projection
@EqualsAndHashCode(includes = 'name')
class EqualTopicConfig {
    @Donor ResolvedTopic topic
    @Take({ topic.physicalName }) String name
}

@Projection
class EqualTopicSet {
    @Donor CollectionSources source
    @Project({ source.plain }) Set<EqualTopicConfig> topics
}

@Projection
class ModeConfig {
    @Donor TestMode mode
    @Take({ mode.label }) String label
}

enum TestMode {
    SECOND, FIRST

    String getLabel() { name() }
}

class CollectionSources {
    Set<ResolvedTopic> plain
    SortedSet<ResolvedTopic> sorted
    NavigableSet<ResolvedTopic> navigable
    EnumSet<TestMode> modes
    SortedMap<TopicKey, ResolvedTopic> sortedEntries
    NavigableMap<TopicKey, ResolvedTopic> navigableEntries
    int plainReads

    Set<ResolvedTopic> getPlain() {
        plainReads++
        this.@plain
    }
}
