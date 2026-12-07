// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.supplier.KafkaTopics
import io.schelm.supplier.SupplierKafkaProjection

@Override
Set<RunKey<?>> requires() { [KafkaRenderInputs.INPUTS] as Set }

@Override
Set<RunKey<?>> provides() { [KafkaTopics.TOPICS] as Set }

this.shared.eager(KafkaTopics.TOPICS) { active ->
    SupplierKafkaProjection.topics(active.require(KafkaRenderInputs.INPUTS))
}
