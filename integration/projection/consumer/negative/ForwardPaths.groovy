// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Forward
import io.schelm.projection.Projection

@Projection
class ForwardPaths {
    @Donor DeliveryModel donor
    @Forward(value = { donor.route.endpoit }, members = ['describe']) private LiveEndpoint endpoint
}
