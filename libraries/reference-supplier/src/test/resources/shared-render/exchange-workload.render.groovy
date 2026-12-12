// SPDX-License-Identifier: Apache-2.0
import example.render.SharedTargets
import io.schelm.renderscript.Requires
import io.schelm.supplier.NeutralRenderValues

@Requires('neutral/produced-text') String text
assert text.is(probe.producedText)
@Requires('neutral/exchange') List<String> exchange
assert text.is(exchange.first())
@Requires('standard-supplier/neutral-config') NeutralRenderValues config
probe.observe(config)
assert text == config.configEntries.DEAD_LETTER_TOPIC
SharedTargets.workload(this, config, replicaCount, 'example/replacement:1')
exchange.add('unrelated later entry mutation')
assert config.configEntries.DEAD_LETTER_TOPIC == text
