// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import example.render.SharedTargets

@Override
Set<RunKey<?>> provides() { [SharedTargets.WORKLOAD_IMAGE] as Set }

this.shared.value(SharedTargets.WORKLOAD_IMAGE, 'example/replacement:1')
