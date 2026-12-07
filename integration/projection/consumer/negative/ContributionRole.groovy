// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.*

@Canvas
class CompetingHookRole {
    @Donor RetryInput input
    @Role(Role.Type.CONTRIBUTED) @From({ input.retryDelaySeconds }) long delay

    @Contribute
    private void init() { delay = 1 }
}
