// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.EqualsAndHashCode
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas
import io.schelm.projection.From

@Canvas
class CollectionVariants {
    @Donor CollectionSources source
    @From({ source.plain }) @Project Set<TopicConfig> plain
    @From({ source.sorted }) @Project Set<TopicConfig> sorted
    @From({ source.navigable }) @Project Set<TopicConfig> navigable
    @From({ source.modes }) @Project Set<ModeConfig> modes
    @From({ source.sortedEntries }) @Project Map<TopicKey, TopicConfig> sortedEntries
    @From({ source.navigableEntries }) @Project Map<TopicKey, TopicConfig> navigableEntries

    @From({ source.plain }) Set<ResolvedTopic> borrowedPlain
    @From({ source.sorted }) SortedSet<ResolvedTopic> borrowedSorted
    @From({ source.navigable }) NavigableSet<ResolvedTopic> borrowedNavigable
    @From({ source.modes }) EnumSet<TestMode> borrowedModes
    @From({ source.sortedEntries }) SortedMap<TopicKey, ResolvedTopic> borrowedSortedEntries
    @From({ source.navigableEntries }) NavigableMap<TopicKey, ResolvedTopic> borrowedNavigableEntries
}

@Canvas
@EqualsAndHashCode(includes = 'name')
class EqualTopicConfig {
    @Donor ResolvedTopic topic
    @From({ topic.physicalName }) String name
}

@Canvas
class EqualTopicSet {
    @Donor CollectionSources source
    @From({ source.plain }) @Project Set<EqualTopicConfig> topics
}

@Canvas
class ModeConfig {
    @Donor TestMode mode
    @From({ mode.label }) String label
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
