// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.Kafka
import io.schelm.api.KafkaFacts
import io.schelm.api.KafkaTopic
import io.schelm.renderer.KafkaRenderContext
import io.schelm.renderer.StrimziKafkaUser

/** Checked messaging contract for configuration, topic and user projections. */
interface KafkaRenderInputs {
    Kafka getDomain()
    KafkaFacts getFacts()
    Map<String, String> getNames()
    Map<String, KafkaTopic> getTopics()
    KafkaRenderContext getContext()
    String getBootstrapServers()
    KafkaTopics getManagedTopics()
    StrimziKafkaUser getUser()
}
