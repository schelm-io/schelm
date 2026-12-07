// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import groovy.transform.CompileStatic

/** Ordered snapshot of the supplied views, retaining each view's identity. */
@CompileStatic
final class KafkaTopicBatch implements KafkaTopics {
    final List<KafkaTopicView> rows

    KafkaTopicBatch(List<? extends KafkaTopicView> rows) {
        this.rows = List.copyOf(rows)
    }
}
