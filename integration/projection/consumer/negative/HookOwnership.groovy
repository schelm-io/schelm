// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.*

@Canvas
class MissingHook {
    @Donor RetryInput input
    @HookSlot long delay
}

@Canvas
class InvalidWrites {
    @Donor RetryInput input
    @Take({ input.retryDelaySeconds }) long selected
    @HookSlot long untouched
    @HookSlot long delay
    @HookSlot long later
    long ordinary = 1

    @Initialize
    private void init() {
        delay = later
        later = 1
        delay = 2
        delay = 3
        selected = 4
        ordinary = 5
        input = null
        if (input != null) {
            untouched = 6
        }
    }
}

@Canvas
class BadHookSignature {
    @Donor RetryInput input
    @HookSlot long delay
    @Initialize void init() { delay = 1 }
}

@Canvas
class DuplicateHooks {
    @Donor RetryInput input
    @HookSlot long delay
    @Initialize private void first() { delay = 1 }
    @Initialize private void second() { delay = 2 }
}
