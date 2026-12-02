// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.NeutralRenderValues
import example.render.SharedTargets
import supplier.render.SupplierRender

@Override
Set<RunKey<?>> provides() { [SharedTargets.TEXT] as Set }

@Override
Set<RunKey<?>> requires() { [NeutralRenderValues.CONFIG, SharedTargets.EXCHANGE] as Set }

def config = this.shared.require(NeutralRenderValues.CONFIG)
probe.observe(config)
String text = new String(config.names.deadLetter)
probe.producedText = text
this.shared.value(SharedTargets.TEXT, text)
this.shared.require(SharedTargets.EXCHANGE).add(text)
SupplierRender.renderConfig(this, config)
