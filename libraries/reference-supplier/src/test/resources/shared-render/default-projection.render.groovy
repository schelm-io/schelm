// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import example.render.SharedTargets

@Override
Set<RunKey<?>> provides() { [SharedTargets.WORKLOAD_IMAGE] as Set }

this.shared.lazy(SharedTargets.WORKLOAD_IMAGE) { active ->
    probe.resolveDefault(active.require(new RunKey('neutral/default-image-input', String)))
}
