// SPDX-License-Identifier: Apache-2.0
package example

import static example.TopicListProbe.expectUnmodifiable

class CollectionVariantsProbe {
    static void verify() {
        def first = new ResolvedTopic(physicalName: 'first')
        def second = new ResolvedTopic(physicalName: 'second')
        def third = new ResolvedTopic(physicalName: 'third')
        def low = new TopicKey(1)
        def high = new TopicKey(2)
        Comparator<ResolvedTopic> topicOrder = { left, right -> right.physicalName <=> left.physicalName } as Comparator
        Comparator<TopicKey> keyOrder = { left, right -> right.number <=> left.number } as Comparator
        def source = new CollectionSources(
                plain: new LinkedHashSet([first, second]),
                sorted: new TreeSet(topicOrder),
                navigable: new TreeSet(topicOrder),
                modes: EnumSet.of(TestMode.FIRST, TestMode.SECOND),
                sortedEntries: new TreeMap(keyOrder),
                navigableEntries: new TreeMap(keyOrder))
        source.sorted.addAll([first, second])
        source.navigable.addAll([first, second])
        source.sortedEntries.putAll([(low): first, (high): second])
        source.navigableEntries.putAll([(low): first, (high): first])
        def view = new CollectionVariants(source)

        assert source.plainReads == 2 // One selection per projected and borrowed slot.
        assert view.plain*.name == ['first', 'second']
        assert view.plain*.topic.toList()[0].is(first)
        assert !view.plain.is(source.plain)
        assert view.borrowedPlain.is(source.plain)

        [[view.sorted, view.borrowedSorted, source.sorted],
         [view.navigable, view.borrowedNavigable, source.navigable]].each { owned, borrowed, donor ->
            assert owned instanceof Set && !(owned instanceof SortedSet)
            assert owned*.name == ['second', 'first']
            assert owned*.name == donor.collect { ResolvedTopic topic -> new TopicConfig(topic) }*.name
            assert owned.iterator().next().topic.is(second)
            assert !owned.is(donor)
            assert borrowed.is(donor) && borrowed.comparator().is(topicOrder)
            expectUnmodifiable { owned.add(new TopicConfig(third)) }
            expectUnmodifiable { owned.remove(owned.iterator().next()) }
            expectUnmodifiable {
                def iterator = owned.iterator()
                iterator.next()
                iterator.remove()
            }
            donor.remove(first)
            borrowed.add(third)
            assert donor.toList()[0].is(third)
            assert borrowed*.physicalName == ['third', 'second']
            assert owned*.name == ['second', 'first']
        }
        assert !view.sorted.iterator().next().is(view.navigable.iterator().next())
        assert view.borrowedNavigable.first().is(third)

        assert view.modes*.label == ['SECOND', 'FIRST']
        assert view.modes.iterator().next().mode.is(TestMode.SECOND)
        assert view.modes instanceof Set && !(view.modes instanceof EnumSet)
        assert view.borrowedModes.is(source.modes)
        source.modes.remove(TestMode.FIRST)
        assert view.borrowedModes.toList() == [TestMode.SECOND]
        assert view.modes*.label == ['SECOND', 'FIRST']

        [[view.sortedEntries, view.borrowedSortedEntries, source.sortedEntries],
         [view.navigableEntries, view.borrowedNavigableEntries, source.navigableEntries]].each { owned, borrowed, donor ->
            assert owned instanceof Map && !(owned instanceof SortedMap)
            assert owned.keySet().toList() == [high, low]
            assert owned.keySet().iterator().next().is(high)
            assert owned.get(high).topic.is(donor.get(high))
            assert owned.get(low).topic.is(donor.get(low))
            assert !owned.get(high).is(owned.get(low))
            assert borrowed.is(donor) && borrowed.comparator().is(keyOrder)
            expectUnmodifiable { owned.put(low, new TopicConfig(third)) }
            donor.remove(high)
            borrowed.put(new TopicKey(3), third)
            assert borrowed.size() == 2 && !borrowed.containsKey(high)
            assert owned.keySet().toList() == [high, low]
        }
        assert view.borrowedNavigableEntries.firstEntry().value.is(third)

        expectUnmodifiable { view.plain.clear() }
        source.plain.clear()
        assert view.borrowedPlain.isEmpty() && view.plain*.name == ['first', 'second']
        source.sorted.clear()
        source.navigable.clear()
        source.modes.clear()
        source.sortedEntries.clear()
        source.navigableEntries.clear()
        def empty = new CollectionVariants(source)
        assert [empty.plain, empty.sorted, empty.navigable, empty.modes].every { it.isEmpty() }
        assert empty.sortedEntries.isEmpty() && empty.navigableEntries.isEmpty()
        assert !empty.plain.is(source.plain)

        verifyFailures(first)
    }

    private static void verifyFailures(ResolvedTopic good) {
        assert failureFor('selected set is null', null).cause == null
        assert failureFor('null donor at index 1', new LinkedHashSet([good, null])).cause == null

        def cause = new IOException('test set child failure')
        def broken = new ResolvedTopic(failure: cause)
        assert failureFor('child construction failed at index 1', new LinkedHashSet([good, broken])).cause.is(cause)

        def duplicate = new ResolvedTopic(physicalName: good.physicalName)
        def selected = new LinkedHashSet([good, duplicate])
        assert selected.size() == 2 && !duplicate.is(good)
        assert failureFor('equal projected element at index 1', selected).cause == null
        assert selected.toList()[1].is(duplicate) && selected.size() == 2
    }

    private static IllegalArgumentException failureFor(String detail, Set<ResolvedTopic> selected) {
        try {
            new EqualTopicSet(new CollectionSources(plain: selected))
        } catch (IllegalArgumentException failure) {
            assert failure.message == "example.EqualTopicSet.topics: ${detail}"
            return failure
        }
        throw new AssertionError('expected set projection failure')
    }
}
