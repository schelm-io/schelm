// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import bindingfixture.supplier.RenderView
import io.schelm.projection.Project
import io.schelm.renderscript.DonorSource
import io.schelm.renderscript.Requires
import io.schelm.targets.pinned.ConfigMap

@Project RenderView defaults

@Project
@DonorSource(donor = 'alternate', shared = 'fixture/reporting', type = Message)
@DonorSource(donor = 'application', binding = 'model')
RenderView reporting

@Requires('fixture/reporting') Message report
@Requires('fixture/alternate') Message alternate
@Requires Message primary
assert !defaults.is(reporting)
assert defaults.alternate.is(alternate)
assert reporting.alternate.is(report)
assert reporting.message.is(primary)
assert defaults.message.is(reporting.message)
assert reporting.application.is(model)
assert reporting.class.is(RenderView)
assert report.class.is(Message)
assert reporting.class.classLoader.is(report.class.classLoader)

render(ConfigMap) {
    apiVersion 'v1'; kind 'ConfigMap'
    metadata { name 'reporting' }
    data([defaultMessage: defaults.text, mappedMessage: reporting.text])
}
