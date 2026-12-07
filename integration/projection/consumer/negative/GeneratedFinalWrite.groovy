// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.TypeChecked

@TypeChecked
class GeneratedFinalWrite {
    static void rewrite(AppConfig value, Resolved replacement) {
        value.resolved = replacement
        value.name = 'rewritten'
    }

    static void rewriteLists(TopicListConfig value) {
        value.topics = []
        value.borrowedTopics = []
    }

    static void rewriteMaps(TopicMapConfig value) {
        value.topics = [:]
        value.borrowedTopics = [:]
    }

    static void rewriteSets(CollectionVariants value) {
        value.sorted = new LinkedHashSet<TopicConfig>()
        value.borrowedNavigable = new TreeSet<ResolvedTopic>()
    }
}
