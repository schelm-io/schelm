// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.NeutralRenderValues
import example.render.SharedTargets

@Override
Set<RunKey<?>> requires() { [NeutralRenderValues.CONFIG, SharedTargets.TEXT, SharedTargets.EXCHANGE] as Set }

String text = this.shared.require(SharedTargets.TEXT)
assert text.is(probe.producedText)
assert text.is(this.shared.require(SharedTargets.EXCHANGE).first())
def config = this.shared.require(NeutralRenderValues.CONFIG)
probe.observe(config)
assert text == config.configEntries.DEAD_LETTER_TOPIC
SharedTargets.workload(this, config, replicaCount, 'example/replacement:1')
this.shared.require(SharedTargets.EXCHANGE).add('unrelated later entry mutation')
assert config.configEntries.DEAD_LETTER_TOPIC == text
