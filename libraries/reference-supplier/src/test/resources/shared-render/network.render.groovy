// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderscript.Requires
import io.schelm.supplier.NeutralRenderValues
import example.render.SharedTargets

@Requires('standard-supplier/neutral-config') NeutralRenderValues config
probe.observe(config)
SharedTargets.network(this, config)
