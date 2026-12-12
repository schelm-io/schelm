// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderscript.Requires
import io.schelm.supplier.NeutralRenderValues
import supplier.render.SupplierRender

@Requires('standard-supplier/neutral-config') NeutralRenderValues config
SupplierRender.renderConfig(this, config)
