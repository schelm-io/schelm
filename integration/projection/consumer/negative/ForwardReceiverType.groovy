// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Wrap
import io.schelm.projection.Canvas

class ForwardReceiverInput {
    GString name
}

@Canvas
class ForwardReceiverType {
    @Donor ForwardReceiverInput donor
    @From({ donor.name }) @Wrap(members = ['length']) private String name
}
