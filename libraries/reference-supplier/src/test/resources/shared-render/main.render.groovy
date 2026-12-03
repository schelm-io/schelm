// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.NeutralRenderValues

@Override
Set<RunKey<?>> provides() { [NeutralRenderValues.CONFIG] as Set }

this.shared.eager(NeutralRenderValues.CONFIG) { active ->
    probe.prepare(metadata, environment, model, applicationSetting)
}
probe.observe(this.shared.require(NeutralRenderValues.CONFIG))
