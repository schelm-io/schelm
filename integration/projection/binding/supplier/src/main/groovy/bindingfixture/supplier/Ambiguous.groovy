// SPDX-License-Identifier: Apache-2.0
package bindingfixture.supplier

import io.schelm.projection.Canvas
import io.schelm.projection.Donor
import io.schelm.renderscript.FromBinding
import io.schelm.renderscript.Requires

@Canvas
class Ambiguous {
    @Donor @FromBinding('model') @Requires Message message
}
