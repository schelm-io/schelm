// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.*

import java.time.Duration

@Canvas
class ContributionType {
    @Donor RetryInput input
    @Role(Role.Type.CONTRIBUTED) String delay

    @Contribute
    private void init() {
        Duration computed = Duration.ofSeconds(input.retryDelaySeconds)
        delay = computed
    }
}
