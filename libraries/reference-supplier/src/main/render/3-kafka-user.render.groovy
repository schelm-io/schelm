// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderer.StrimziKafkaUser
import io.schelm.renderscript.Requires
import supplier.render.SupplierRender

@Requires('standard-supplier/kafka-user') StrimziKafkaUser kafkaUser
SupplierRender.renderUser(this, kafkaUser)
