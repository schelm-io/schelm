// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import bindingfixture.supplier.RenderView
import io.schelm.projection.Project
import io.schelm.renderscript.DonorSource
import io.schelm.renderscript.DonorSources
import io.schelm.renderscript.Requires
import io.schelm.targets.pinned.ConfigMap

@Project
@DonorSources([
    @DonorSource(donor = 'alternate', shared = 'fixture/reporting'),
    @DonorSource(donor = 'message', shared = 'fixture/reporting')
])
RenderView reporting

@Requires('fixture/reporting') Message report
assert reporting.alternate.is(report)
assert reporting.message.is(report)
assert reporting.application.is(model)

render(ConfigMap) {
    apiVersion 'v1'; kind 'ConfigMap'
    metadata { name 'reporting-only' }
    data([message: reporting.text])
}
