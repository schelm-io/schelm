// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.supplier.SupplierKafkaProjection

@Override
Set<RunKey<?>> provides() { [KafkaRenderInputs.INPUTS] as Set }

this.shared.eager(KafkaRenderInputs.INPUTS) { active ->
    SupplierKafkaProjection.resolve(metadata, environment, model)
}
