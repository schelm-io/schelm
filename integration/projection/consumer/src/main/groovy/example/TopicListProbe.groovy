// SPDX-License-Identifier: Apache-2.0
package example

class TopicListProbe {
    static void verify() {
        def first = new ResolvedTopic(physicalName: 'first')
        def second = new ResolvedTopic(physicalName: 'second')
        def draft = new ResolvedTopic(physicalName: 'draft')
        List<ResolvedTopic> selected = [second, first, second]
        def source = new TopicCatalog(selected, [draft])
        def view = new TopicListConfig(source)

        assert source.selectedReads == 1
        assert selected == [second, first, second]
        assert source.draftTopics == [draft]
        def handwritten = source.topics.collect { ResolvedTopic topic -> new TopicConfig(topic) }
        assert view.topics*.name == ['second', 'first', 'second']
        assert view.topics*.name == handwritten*.name
        assert !view.topics.is(selected)
        assert !view.topics[0].is(view.topics[2])
        selected.eachWithIndex { topic, index ->
            assert view.topics[index].topic.is(topic)
            assert handwritten[index].topic.is(topic)
            assert !view.topics[index].is(handwritten[index])
        }
        assert view.borrowedTopics.is(selected) && view.borrowedTopics[0].is(second)

        selected.remove(0)
        selected.add(draft)
        assert view.borrowedTopics == [first, second, draft]
        assert view.topics*.name == ['second', 'first', 'second']
        expectUnmodifiable { view.topics.remove(0) }
        expectUnmodifiable { view.topics[0] = new TopicConfig(draft) }
        expectUnmodifiable {
            def iterator = view.topics.iterator()
            iterator.next()
            iterator.remove()
        }
        assert view.topics*.name == ['second', 'first', 'second']
        assert selected == [first, second, draft]

        List<ResolvedTopic> empty = []
        def emptyView = new TopicListConfig(new TopicCatalog(empty, [draft]))
        assert emptyView.topics.empty && !emptyView.topics.is(empty)
        assert emptyView.borrowedTopics.is(empty)

        TopicCatalog.metaClass.getTopics = { -> delegate.draftTopics }
        try {
            def dynamic = new TopicListConfig(new TopicCatalog(selected, source.draftTopics))
            assert dynamic.topics*.name == ['draft']
            assert dynamic.topics[0].topic.is(draft)
            assert dynamic.borrowedTopics.is(selected)
        } finally {
            GroovySystem.metaClassRegistry.removeMetaClass(TopicCatalog)
        }

        verifyFailures(first)
    }

    static void expectUnmodifiable(Closure<?> mutate) {
        try {
            mutate()
            assert false : 'expected an unmodifiable projected container'
        } catch (UnsupportedOperationException expected) {
            // Expected from the JDK's structural read-only wrapper.
        }
    }

    private static void verifyFailures(ResolvedTopic good) {
        expectFailure('selected list is null', null) {
            new TopicListConfig(new TopicCatalog(null, []))
        }
        expectFailure('null donor at index 1', null) {
            new TopicListConfig(new TopicCatalog([good, null, good], []))
        }
        def failure = new IOException('test child getter failure')
        def broken = new ResolvedTopic(failure: failure)
        expectFailure('child construction failed at index 1', failure) {
            new TopicListConfig(new TopicCatalog([good, broken, good], []))
        }
    }

    private static void expectFailure(String detail, Throwable cause, Closure<?> construct) {
        try {
            construct()
            assert false : 'expected list projection failure'
        } catch (IllegalArgumentException failure) {
            assert failure.message == "example.TopicListConfig.topics: ${detail}"
            assert cause == null ? failure.cause == null : failure.cause.is(cause)
        }
    }
}
