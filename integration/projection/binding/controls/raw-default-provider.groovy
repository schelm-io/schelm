// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import io.schelm.renderscript.Provides

@Provides('type/bindingfixture.supplier.Message') Message primary = new Message('primary')
@Provides('fixture/alternate') Message alternate = new Message('alternate')
