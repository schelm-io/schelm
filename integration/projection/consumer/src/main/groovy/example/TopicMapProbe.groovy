// SPDX-License-Identifier: Apache-2.0
package example

import static example.TopicListProbe.expectUnmodifiable

class TopicMapProbe {
    static void verify() {
        def first = new TopicKey(1)
        def second = new TopicKey(2)
        def third = new TopicKey(3)
        def draftKey = new TopicKey(4)
        def repeated = new ResolvedTopic(physicalName: 'repeated')
        def other = new ResolvedTopic(physicalName: 'other')
        def draft = new ResolvedTopic(physicalName: 'draft')
        Map<TopicKey, ResolvedTopic> selected = [(second): repeated, (first): other, (third): repeated]
        Map<TopicKey, ResolvedTopic> drafts = [(draftKey): draft]
        def source = new TopicMapCatalog(selected, drafts)
        def view = new TopicMapConfig(source)

        assert source.selectedReads == 1
        assert selected.keySet().toList() == [second, first, third]
        assert selected.values().toList() == [repeated, other, repeated]
        assert drafts == [(draftKey): draft]
        Map<TopicKey, TopicConfig> handwritten = new LinkedHashMap<>()
        source.topics.each { key, topic -> handwritten.put(key, new TopicConfig(topic)) }
        assert !view.topics.is(selected)
        assert view.topics.keySet().toList() == [second, first, third]
        assert view.topics.values()*.name == ['repeated', 'other', 'repeated']
        assert view.topics.values()*.name == handwritten.values()*.name
        view.topics.entrySet().toList().eachWithIndex { entry, index ->
            assert entry.key.is(selected.keySet().toList()[index])
            assert entry.value.topic.is(selected.get(entry.key))
            assert entry.value.topic.is(handwritten.get(entry.key).topic)
            assert !entry.value.is(handwritten.get(entry.key))
        }
        assert !view.topics.get(second).is(view.topics.get(third))
        assert view.borrowedTopics.is(selected) && view.borrowedTopics.get(second).is(repeated)
        assert view.borrowedTopics.keySet().iterator().next().is(second)

        verifyUnmodifiable(view.topics, second, draftKey)

        selected.remove(first)
        view.borrowedTopics.put(draftKey, draft)
        assert selected.get(draftKey).is(draft)
        assert view.borrowedTopics.keySet().toList() == [second, third, draftKey]
        assert view.topics.keySet().toList() == [second, first, third]
        repeated.physicalName = 'changed'
        assert view.topics.get(second).topic.physicalName == 'changed'
        assert view.topics.get(second).name == 'repeated'

        Map<TopicKey, ResolvedTopic> empty = [:]
        def emptyView = new TopicMapConfig(new TopicMapCatalog(empty, drafts))
        assert emptyView.topics.isEmpty() && !emptyView.topics.is(empty)
        assert emptyView.borrowedTopics.is(empty)

        TopicMapCatalog.metaClass.getTopics = { -> delegate.draftTopics }
        try {
            def dynamic = new TopicMapConfig(new TopicMapCatalog(selected, drafts))
            assert dynamic.topics.keySet().iterator().next().is(draftKey)
            assert dynamic.topics.get(draftKey).topic.is(draft)
            assert dynamic.borrowedTopics.is(selected)
        } finally {
            GroovySystem.metaClassRegistry.removeMetaClass(TopicMapCatalog)
        }

        verifyFailures(second, first, repeated)
    }

    private static void verifyUnmodifiable(Map<TopicKey, TopicConfig> owned, TopicKey existing, TopicKey newKey) {
        expectUnmodifiable { owned.put(newKey, owned.get(existing)) }
        expectUnmodifiable { owned.remove(existing) }
        expectUnmodifiable { owned.entrySet().iterator().next().setValue(owned.get(existing)) }
        [owned.entrySet(), owned.keySet(), owned.values()].each { view ->
            expectUnmodifiable { view.remove(view.iterator().next()) }
            expectUnmodifiable {
                def iterator = view.iterator()
                iterator.next()
                iterator.remove()
            }
        }
        assert owned.size() == 3
    }

    private static void verifyFailures(TopicKey firstKey, TopicKey secondKey, ResolvedTopic good) {
        assert failureFor('selected map is null', null).cause == null
        assert failureFor('null key at entry 1', [(firstKey): good, (null): good]).cause == null
        assert failureFor('null donor at entry 1', [(firstKey): good, (secondKey): null]).cause == null
        assert failureFor('key type mismatch at entry 1', [(firstKey): good, 'invalid key': good]).cause instanceof ClassCastException
        assert failureFor('child construction failed at entry 1', [(firstKey): good, (secondKey): 'invalid donor'])
                .cause instanceof ClassCastException

        def cause = new IOException('test child getter failure')
        def broken = new ResolvedTopic(failure: cause)
        assert failureFor('child construction failed at entry 1', [(firstKey): good, (secondKey): broken]).cause.is(cause)

        def equivalentKey = new TopicKey(firstKey.number)
        assert equivalentKey == firstKey && !equivalentKey.is(firstKey)
        Map<TopicKey, ResolvedTopic> identity = new IdentityHashMap<>()
        identity.put(firstKey, good)
        identity.put(equivalentKey, good)
        assert identity.size() == 2
        assert failureFor('key collision at entry 1', identity).cause == null
        assert identity.size() == 2
    }

    private static IllegalArgumentException failureFor(String detail, Map<?, ?> selected) {
        try {
            new TopicMapConfig(new TopicMapCatalog(selected, [:]))
        } catch (IllegalArgumentException failure) {
            assert failure.message == "example.TopicMapConfig.topics: ${detail}"
            return failure
        }
        throw new AssertionError('expected map projection failure')
    }
}
