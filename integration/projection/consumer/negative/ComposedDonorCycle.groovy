// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Canvas
import io.schelm.projection.Donor

@CycleB
@interface CycleA {}

@CycleA @Donor
@interface CycleB {}

@Canvas
class ComposedDonorCycle {
    @CycleA Resolved input
}
