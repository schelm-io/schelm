// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.supplier.NeutralRenderValues
import io.schelm.supplier.SupplierKafkaProjection

@Override
Set<RunKey<?>> requires() { [KafkaRenderInputs.INPUTS, SupplierKafkaProjection.USER] as Set }

@Override
Set<RunKey<?>> provides() { [NeutralRenderValues.CONFIG] as Set }

// This Application owns entry selection and supplies its settings before completion.
this.shared.eager(NeutralRenderValues.CONFIG) { active ->
    NeutralRenderValues.complete(metadata, environment, active.require(KafkaRenderInputs.INPUTS).names, model.config)
}
