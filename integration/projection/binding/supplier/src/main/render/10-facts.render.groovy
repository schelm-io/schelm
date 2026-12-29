// SPDX-License-Identifier: Apache-2.0
import io.schelm.binding.BindingNames
import bindingfixture.supplier.Message
import io.schelm.binding.Provides
import io.schelm.binding.Requires

@Provides(BindingNames.DEFAULT_NAME) Message primary = new Message('primary')
@Provides('fixture/alternate') Message alternate = new Message('alternate')
