// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.RenderView
import io.schelm.projection.Project
import io.schelm.renderscript.Provides

@Project RenderView preview
if (binding.hasVariable('model')) return
@Provides @Project RenderView view
