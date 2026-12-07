// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderer.ConfigMapProjection
import io.schelm.consumer.WorkerConfigEntriesProjection
import io.schelm.renderexec.RunKey
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.supplier.SupplierKafkaProjection
import supplier.render.SupplierRender

@Override
Set<RunKey<?>> requires() { [KafkaRenderInputs.INPUTS, SupplierKafkaProjection.USER] as Set }

def kafka = this.shared.require(KafkaRenderInputs.INPUTS)
SupplierRender.renderConfig(this, [configMapName: ConfigMapProjection.runtimeName(metadata.id),
    configEntries: WorkerConfigEntriesProjection.from(model, kafka.names)])
