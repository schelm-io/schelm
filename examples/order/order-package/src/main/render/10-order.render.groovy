// SPDX-License-Identifier: Apache-2.0
import order.render.OrderViews
import io.schelm.renderexec.RunKey
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.supplier.SupplierKafkaProjection
import supplier.render.SupplierRender

@Override
Set<RunKey<?>> requires() { [KafkaRenderInputs.INPUTS, SupplierKafkaProjection.USER] as Set }

Map<String, String> names = this.shared.require(KafkaRenderInputs.INPUTS).names
SupplierRender.renderConfig(this, OrderViews.from(metadata, names, model))
