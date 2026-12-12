// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderscript.Provides
import io.schelm.supplier.NeutralRenderValues

@Provides('standard-supplier/neutral-config') NeutralRenderValues config =
    probe.prepareStandalone(metadata, environment, model, applicationSetting)
@Provides('neutral/exchange') List<String> exchange = []
