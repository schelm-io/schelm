// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderer.StrimziKafkaUser
import io.schelm.renderscript.Requires
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.supplier.NeutralRenderValues
import example.render.SharedTargets
import supplier.render.SupplierRender

@Requires('standard-supplier/kafka-inputs') KafkaRenderInputs kafka
@Requires('standard-supplier/kafka-user') StrimziKafkaUser kafkaUser
NeutralRenderValues config = probe.prepare(metadata, environment, model, applicationSetting, kafka)
SupplierRender.renderConfig(this, config)
SharedTargets.workload(this, config, replicaCount, 'example/replacement:1')
SharedTargets.network(this, config)
