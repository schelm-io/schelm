// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.NeutralRenderValues
import example.render.SharedTargets

@Override
Set<RunKey<?>> requires() { [NeutralRenderValues.CONFIG, SharedTargets.WORKLOAD_IMAGE] as Set }

def config = this.shared.require(NeutralRenderValues.CONFIG)
probe.observe(config)
SharedTargets.workload(this, config, replicaCount, this.shared.require(SharedTargets.WORKLOAD_IMAGE))
