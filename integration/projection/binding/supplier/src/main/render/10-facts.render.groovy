// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import io.schelm.renderscript.Provides
import io.schelm.renderscript.Requires

@Provides(Requires.DEFAULT_NAME) Message primary = new Message('primary')
@Provides('fixture/alternate') Message alternate = new Message('alternate')
