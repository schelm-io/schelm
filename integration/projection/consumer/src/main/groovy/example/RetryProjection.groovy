// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Role
import io.schelm.projection.Contribute
import io.schelm.projection.Project
import io.schelm.projection.Canvas
import io.schelm.projection.From

import java.time.Duration

@Canvas
class RetryProjection {
    @Donor RetryInput input
    @From({ Duration.ofSeconds(input.retryDelaySeconds) }) Duration configuredDelay
    @From({ input.endpoint }) @Project EndpointSnapshot endpoint
    @Role(Role.Type.CONTRIBUTED) Duration initialDelay
    @Role(Role.Type.CONTRIBUTED) Duration maxDelay
    String localNote

    @Contribute
    private void contributeRetry() {
        RetryWindow window = input.retryWindow(configuredDelay, endpoint.host)
        initialDelay = window.initial()
        maxDelay = window.maximum(initialDelay)
    }
}

class RetryInput {
    long retryDelaySeconds
    LiveEndpoint endpoint
    int calls
    String seenHost

    RetryWindow retryWindow(Duration delay, String host) {
        calls++
        seenHost = host
        new RetryWindow(delay)
    }
}

class RetryWindow {
    private final Duration delay

    RetryWindow(Duration delay) { this.delay = delay }

    Duration initial() { delay }

    Duration maximum(Duration initial) { initial.plus(delay) }
}
