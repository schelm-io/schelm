// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.*

@Donor
@interface InputSlot {}

@Canvas
class ComposedDonorRoles {
    @Donor Resolved source
    @InputSlot @From({ source }) Resolved derived
    @InputSlot @Project Resolved projected
    @InputSlot @Wrap(members = ['name']) private Resolved forwarded
    @InputSlot @Role(Role.Type.UNMANAGED) Resolved unmanaged
    @InputSlot static Resolved shared
}
