// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderscript.Requires
import io.schelm.supplier.NeutralRenderValues
import example.render.SharedTargets

@Requires('standard-supplier/neutral-config') NeutralRenderValues config
probe.observe(config)
@Requires('neutral/workload-image') String image
SharedTargets.workload(this, config, replicaCount, image)
