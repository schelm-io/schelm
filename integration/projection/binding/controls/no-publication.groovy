// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.RenderView
import io.schelm.renderscript.Provides

@Override
protected Set<Class<?>> projectionTypes() { [RenderView] as Set }

project(RenderView)
if (binding.hasVariable('model')) return
@Provides RenderView view = project(RenderView)
