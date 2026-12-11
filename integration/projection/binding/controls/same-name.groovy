// SPDX-License-Identifier: Apache-2.0
package bindingfixture.supplier

import io.schelm.renderscript.Provides

class Message {}

throw new AssertionError('declaration-control-body-executed')
@Provides Message shadow = new Message()
