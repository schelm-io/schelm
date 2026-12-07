// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.renderexec.RunKey

/** Ordered inputs to the reusable KafkaTopic RenderScript. */
interface KafkaTopics {
    RunKey<KafkaTopics> TOPICS = new RunKey<>('standard-supplier/kafka-topics', KafkaTopics)

    List<KafkaTopicView> getRows()
}
