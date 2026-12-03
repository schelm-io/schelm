// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.NeutralRenderValues
import io.schelm.supplier.SupplierKafkaProjection

@Override
Set<RunKey<?>> provides() { [NeutralRenderValues.CONFIG] as Set }

// This Application owns entry selection and supplies its settings before completion.
this.shared.eager(NeutralRenderValues.CONFIG) { active ->
    Map resolved = SupplierKafkaProjection.resolve(metadata, environment, model)
    NeutralRenderValues.complete(metadata, environment, resolved, model.config)
}
