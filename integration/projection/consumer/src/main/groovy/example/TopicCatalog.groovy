// SPDX-License-Identifier: Apache-2.0
package example

class TopicCatalog {
    private final List<ResolvedTopic> selected
    List<ResolvedTopic> draftTopics
    int selectedReads

    TopicCatalog(List<ResolvedTopic> selected, List<ResolvedTopic> draftTopics) {
        this.selected = selected
        this.draftTopics = draftTopics
    }

    List<ResolvedTopic> getTopics() {
        selectedReads++
        selected
    }

    List<ResolvedTopic> getBorrowedTopics() {
        selected
    }
}

class ResolvedTopic {
    String physicalName
    Exception failure

    String getPhysicalName() {
        if (failure != null) throw failure
        this.@physicalName
    }
}
