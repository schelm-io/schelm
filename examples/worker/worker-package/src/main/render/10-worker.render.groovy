// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderer.StrimziKafkaUser
import io.schelm.renderscript.Requires
import io.schelm.renderer.ConfigMapProjection
import io.schelm.consumer.WorkerConfigEntriesProjection
import io.schelm.worker.WorkerRenderData
import supplier.render.SupplierRender

@Requires WorkerRenderData worker
@Requires('standard-supplier/kafka-user') StrimziKafkaUser kafkaUser
SupplierRender.renderConfig(this, [configMapName: ConfigMapProjection.runtimeName(metadata.id),
    configEntries: WorkerConfigEntriesProjection.from(worker)])
