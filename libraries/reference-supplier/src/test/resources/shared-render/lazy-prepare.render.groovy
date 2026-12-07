// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.NeutralRenderValues
import example.render.SharedTargets

@Override
Set<RunKey<?>> provides() { [NeutralRenderValues.CONFIG, SharedTargets.EXCHANGE] as Set }

def observer = probe
def selectedMetadata = metadata
def selectedEnvironment = environment
def selectedApplication = model
String setting = applicationSetting
this.shared.lazy(NeutralRenderValues.CONFIG) { active ->
    observer.prepareLazy(selectedMetadata, selectedEnvironment, selectedApplication, setting)
}
this.shared.value(SharedTargets.EXCHANGE, [])
