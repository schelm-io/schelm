// SPDX-License-Identifier: Apache-2.0
import io.schelm.supplier.NeutralRenderValues
import example.render.SharedTargets
import supplier.render.SupplierRender

NeutralRenderValues config = probe.prepare(metadata, environment, model, applicationSetting)
SupplierRender.renderConfig(this, config)
SharedTargets.workload(this, config, replicaCount, 'example/replacement:1')
SharedTargets.network(this, config)
SupplierRender.renderKafka(this, config)
