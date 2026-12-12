// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import io.schelm.renderscript.Provides

if (true) throw new AssertionError('declaration-control-body-executed')
@Provides('type/bindingfixture.supplier.Message') String wrong = 'wrong'
@Provides('fixture/alternate') Message alternate = new Message('alternate')
