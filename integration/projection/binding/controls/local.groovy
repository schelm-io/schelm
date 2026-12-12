// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import bindingfixture.supplier.RenderView
import io.schelm.renderscript.Requires
import io.schelm.targets.pinned.ConfigMap

@Override
protected Set<Class<?>> projectionTypes() { [RenderView] as Set }

RenderView view = project(RenderView)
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
