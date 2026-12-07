// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Wrap
import io.schelm.projection.Canvas

@Canvas
class ForwardPaths {
    @Donor DeliveryModel donor
    @From({ donor.route.endpoit }) @Wrap(members = ['describe']) private LiveEndpoint endpoint
}
