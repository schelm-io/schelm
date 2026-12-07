// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Canvas
import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Project

class TypedTopicSources {
    List<Topic> topics
    List<List<String>> groups
    Map<String, Topic> indexed
    int topicReads
    int mapReads

    List<Topic> getTopics() { topicReads++; this.@topics }
    Map<String, Topic> getIndexed() { mapReads++; this.@indexed }
}

@Canvas
class TypedTopicCanvas {
    @Donor TypedTopicSources source
    @From({ source.topics }) @Project({ it.name }) List<String> inferredNames
    @From({ source.topics }) @Project({ Topic topic -> topic.name }) List<String> elementNames
    @From({ source.topics }) @Project({ List<Topic> topics -> topics.collect { it.name } })
    List<String> wholeNames
    @From({ source.topics }) @Project({ Collection<Topic> topics -> topics.size() }) int count
    @From({ source.groups }) @Project({ List<String> group -> group.join('/') }) List<String> groupLabels
    @From({ source.groups }) @Project({ List<List<String>> groups -> groups.flatten().size() }) int totalNames
    @From({ source.indexed }) @Project({ it.name }) Map<String, String> inferredValues
    @From({ source.indexed }) @Project({ Topic topic -> topic.name }) Map<String, String> values
    @From({ source.indexed }) @Project({ String key, Topic topic -> "${key}:${topic.name}".toString() })
    Map<String, String> keyed
    @From({ source.indexed }) @Project({ Map.Entry<String, Topic> entry -> "${entry.key}:${entry.value.name}".toString() })
    Map<String, String> entries
    @From({ source.indexed }) @Project({ Map<String, Topic> topics -> topics.keySet().toList() })
    List<String> wholeKeys
    @From({ source.indexed }) @Project({ Map<String, Topic> topics -> topics })
    Map<String, Topic> wholeAlias
}

class TypedTopicCanvasProbe {
    static void verify() {
        def events = new Topic(name: 'events')
        def audit = new Topic(name: 'audit')
        def second = new String('second')
        def first = new String('first')
        def source = new TypedTopicSources(topics: [events, audit, events],
            groups: [['alpha', 'beta'], ['gamma']], indexed: [(second): events, (first): audit])
        def view = new TypedTopicCanvas(source)

        assert source.topicReads == 4 && source.mapReads == 6
        assert view.inferredNames == ['events', 'audit', 'events']
        assert view.elementNames == view.inferredNames && view.wholeNames == view.inferredNames
        assert view.count == 3 && view.groupLabels == ['alpha/beta', 'gamma'] && view.totalNames == 3
        assert view.inferredValues == view.values
        assert view.keyed == view.entries && view.entries == [second: 'second:events', first: 'first:audit']
        assert view.entries.keySet().first().is(second) && view.entries.keySet().last().is(first)
        assert view.wholeKeys == ['second', 'first']
        assert view.wholeAlias.is(source.indexed)
        view.wholeAlias['additional'] = audit
        assert source.indexed['additional'].is(audit) && !view.entries.containsKey('additional')
        view.wholeNames.add('locally editable')
        assert view.wholeNames.last() == 'locally editable'
        try {
            view.elementNames.add('not editable')
            assert false: 'expected unmodifiable element projection'
        } catch (UnsupportedOperationException expected) {}
    }
}
