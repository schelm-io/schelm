// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.RenderView
import io.schelm.renderexec.RunKey

@Override
protected Set<Class<?>> projectionTypes() { [RenderView] as Set }

@Override
Set<RunKey<?>> provides() { [RunKey.forType(RenderView)] as Set }

project(RenderView)
