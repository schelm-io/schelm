// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.EqualsAndHashCode
import groovy.transform.TupleConstructor

class TopicMapCatalog {
    private final Map<TopicKey, ResolvedTopic> selected
    Map<TopicKey, ResolvedTopic> draftTopics
    int selectedReads

    TopicMapCatalog(Map<TopicKey, ResolvedTopic> selected, Map<TopicKey, ResolvedTopic> draftTopics) {
        this.selected = selected
        this.draftTopics = draftTopics
    }

    Map<TopicKey, ResolvedTopic> getTopics() {
        selectedReads++
        selected
    }

    Map<TopicKey, ResolvedTopic> getBorrowedTopics() {
        selected
    }
}

@TupleConstructor
@EqualsAndHashCode
class TopicKey {
    final int number

    @Override
    String toString() { 'sensitive key control' }
}
