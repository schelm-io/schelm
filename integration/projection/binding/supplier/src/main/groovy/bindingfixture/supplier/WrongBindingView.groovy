// SPDX-License-Identifier: Apache-2.0
package bindingfixture.supplier

import io.schelm.projection.Canvas
import io.schelm.renderscript.FromBinding

@Canvas
class WrongBindingView {
    @FromBinding('model') Message message
}
