// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Forward
import io.schelm.projection.Canvas

class ForwardReceiverInput {
    GString name
}

@Canvas
class ForwardReceiverType {
    @Donor ForwardReceiverInput donor
    @Forward(value = { donor.name }, members = ['length']) private String name
}
