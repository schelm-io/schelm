// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.*

@Canvas
class CompetingHookRole {
    @Donor RetryInput input
    @HookSlot @Take({ input.retryDelaySeconds }) long delay

    @Initialize
    private void init() { delay = 1 }
}
