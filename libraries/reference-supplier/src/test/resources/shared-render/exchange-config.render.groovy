// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderscript.Provides
import io.schelm.renderscript.Requires
import io.schelm.supplier.NeutralRenderValues
import supplier.render.SupplierRender

@Requires('standard-supplier/neutral-config') NeutralRenderValues config
probe.observe(config)
@Provides('neutral/produced-text') String text = new String(config.names.deadLetter)
probe.producedText = text
@Requires('neutral/exchange') List<String> exchange
exchange.add(text)
SupplierRender.renderConfig(this, config)
