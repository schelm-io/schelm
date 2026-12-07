// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.supplier.KafkaTopics
import io.schelm.supplier.SupplierKafkaProjection

@Override
Set<RunKey<?>> requires() { [KafkaRenderInputs.INPUTS, KafkaTopics.TOPICS] as Set }

@Override
Set<RunKey<?>> provides() { [SupplierKafkaProjection.USER] as Set }

this.shared.require(KafkaTopics.TOPICS)
this.shared.eager(SupplierKafkaProjection.USER) { active ->
    SupplierKafkaProjection.user(active.require(KafkaRenderInputs.INPUTS))
}
