// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderer.StrimziKafkaUser
import io.schelm.renderscript.Requires
import order.render.OrderViews
import io.schelm.order.OrderRenderData
import supplier.render.SupplierRender

@Requires OrderRenderData order
@Requires('standard-supplier/kafka-user') StrimziKafkaUser kafkaUser
SupplierRender.renderConfig(this, OrderViews.from(metadata, order))
