// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import groovy.transform.CompileStatic
import groovy.transform.TupleConstructor
import io.schelm.api.Kafka
import io.schelm.renderer.KafkaRenderContext

/** Resolved domain inputs shared by configuration, Topic admission and User preparation. */
@CompileStatic
@TupleConstructor
final class KafkaRenderInputs {

    final Kafka domain
    final Map<String, String> names
    final KafkaRenderContext context
}
