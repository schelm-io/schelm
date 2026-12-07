// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.*

@Canvas
class MissingHook {
    @Donor RetryInput input
    @Role(Role.Type.CONTRIBUTED) long delay
}

@Canvas
class InvalidWrites {
    @Donor RetryInput input
    @From({ input.retryDelaySeconds }) long selected
    @Role(Role.Type.CONTRIBUTED) long untouched
    @Role(Role.Type.CONTRIBUTED) long delay
    @Role(Role.Type.CONTRIBUTED) long later
    long ordinary = 1

    @Contribute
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
    @Role(Role.Type.CONTRIBUTED) long delay
    @Contribute void init() { delay = 1 }
}

@Canvas
class DuplicateHooks {
    @Donor RetryInput input
    @Role(Role.Type.CONTRIBUTED) long delay
    @Contribute private void first() { delay = 1 }
    @Contribute private void second() { delay = 2 }
}
