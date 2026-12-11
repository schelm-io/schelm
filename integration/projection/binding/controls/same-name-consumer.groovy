// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.Message
import io.schelm.renderscript.Requires

@Requires Message message
throw new AssertionError('declaration-control-body-executed')
