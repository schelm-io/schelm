// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import bindingfixture.supplier.RenderView
import io.schelm.renderexec.RunKey
import io.schelm.targets.pinned.ConfigMap

@Override
protected Set<Class<?>> projectionTypes() { [RenderView] as Set }

RenderView view = project(RenderView)
assert view.application.is(model)
assert view.message.is(this.shared.require(RunKey.forType(Message)))
assert view.alternate.is(this.shared.require(new RunKey('fixture/alternate', Message)))
render(ConfigMap) {
    apiVersion 'v1'; kind 'ConfigMap'
    metadata { name 'projected' }
    data([message: view.text])
}
