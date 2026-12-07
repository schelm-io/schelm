// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import groovy.transform.CompileStatic
import groovy.transform.TupleConstructor
import io.schelm.api.Kafka
import io.schelm.renderer.KafkaRenderContext
import io.schelm.renderexec.RunKey

/** Resolved domain inputs shared by configuration, Topic admission and User preparation. */
@CompileStatic
@TupleConstructor
final class KafkaRenderInputs {
    static final RunKey<KafkaRenderInputs> INPUTS = new RunKey<>('standard-supplier/kafka-inputs', KafkaRenderInputs)

    final Kafka domain
    final Map<String, String> names
    final KafkaRenderContext context
}
