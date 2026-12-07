// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.RenderView
import groovy.transform.Field
import io.schelm.renderexec.RunKey

@Field private static final RunKey<RenderView> VIEW = RunKey.forType(RenderView)

@Override
protected Set<Class<?>> projectionTypes() { [RenderView] as Set }

@Override
Set<RunKey<?>> provides() { [VIEW] as Set }

this.shared.value(VIEW, project(RenderView))
