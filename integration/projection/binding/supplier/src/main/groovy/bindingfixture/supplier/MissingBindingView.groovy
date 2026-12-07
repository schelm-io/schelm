// SPDX-License-Identifier: Apache-2.0
package bindingfixture.supplier

import io.schelm.api.Application
import io.schelm.projection.Canvas
import io.schelm.projection.Donor
import io.schelm.renderscript.FromBinding

@Canvas
class MissingBindingView {
    @Donor @FromBinding('missingModel') Application application
}
