// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.supplier.NeutralRenderValues
import io.schelm.supplier.SupplierKafkaProjection
import example.render.SharedTargets
import supplier.render.SupplierRender

@Override
Set<RunKey<?>> requires() { [KafkaRenderInputs.INPUTS, SupplierKafkaProjection.USER] as Set }

NeutralRenderValues config = probe.prepare(metadata, environment, model, applicationSetting, this.shared.require(KafkaRenderInputs.INPUTS))
SupplierRender.renderConfig(this, config)
SharedTargets.workload(this, config, replicaCount, 'example/replacement:1')
SharedTargets.network(this, config)
