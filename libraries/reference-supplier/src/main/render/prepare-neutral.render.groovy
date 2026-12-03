// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.NeutralRenderValues

@Override
Set<RunKey<?>> provides() { [NeutralRenderValues.CONFIG] as Set }

this.shared.eager(NeutralRenderValues.CONFIG) { active ->
    NeutralRenderValues.prepare(metadata, environment, model)
}
