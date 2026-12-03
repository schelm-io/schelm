// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.NeutralRenderValues
import supplier.render.SupplierRender

@Override
Set<RunKey<?>> requires() { [NeutralRenderValues.CONFIG] as Set }

SupplierRender.renderKafka(this, this.shared.require(NeutralRenderValues.CONFIG))
