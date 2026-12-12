// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderer.StrimziKafkaUser
import io.schelm.renderscript.Requires
import order.render.OrderViews
import io.schelm.supplier.KafkaRenderInputs
import supplier.render.SupplierRender

@Requires('standard-supplier/kafka-inputs') KafkaRenderInputs kafka
@Requires('standard-supplier/kafka-user') StrimziKafkaUser kafkaUser
Map<String, String> names = kafka.names
SupplierRender.renderConfig(this, OrderViews.from(metadata, names, model))
