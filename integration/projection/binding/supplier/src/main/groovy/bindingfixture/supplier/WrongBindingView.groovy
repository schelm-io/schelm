// SPDX-License-Identifier: Apache-2.0
package bindingfixture.supplier

import io.schelm.projection.Canvas
import io.schelm.projection.Donor
import io.schelm.renderscript.FromBinding

@Canvas
class WrongBindingView {
    @Donor @FromBinding('model') Message message
}
