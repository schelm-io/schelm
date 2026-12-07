// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.*

import java.time.Duration

@Projection
class HookType {
    @Donor RetryInput input
    @HookSlot String delay

    @Initialize
    private void init() {
        Duration computed = Duration.ofSeconds(input.retryDelaySeconds)
        delay = computed
    }
}
