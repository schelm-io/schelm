// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import bindingfixture.supplier.RenderView
import io.schelm.projection.Project
import io.schelm.renderscript.Requires
import io.schelm.manifests.kubernetes.configuration.ConfigMap

@Project RenderView view
@Project RenderView second
assert !view.is(second)
assert second.application.is(view.application)
assert second.message.is(view.message)
assert second.alternate.is(view.alternate)
assert view.application.is(model)
@Requires Message primary
assert view.message.is(primary)
@Requires('fixture/alternate') Message alternate
assert view.alternate.is(alternate)
render(ConfigMap) {
    apiVersion 'v1'; kind 'ConfigMap'
    metadata { name 'projected' }
    data([message: view.text])
}
