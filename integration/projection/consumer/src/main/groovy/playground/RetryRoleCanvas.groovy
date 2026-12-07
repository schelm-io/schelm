// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Canvas
import io.schelm.projection.Contribute
import io.schelm.projection.Donor
import io.schelm.projection.Role

import java.time.Duration

import static io.schelm.projection.Role.Type.CONTRIBUTED
import static io.schelm.projection.Role.Type.UNMANAGED

@Canvas(from = { source })
class RetryConfig {
    @Donor RetrySettings source
    String name

    @Role(CONTRIBUTED) Duration initialDelay
    @Role(CONTRIBUTED) Duration maxDelay
    @Role(UNMANAGED) String note = 'draft'

    @Contribute
    private void contributeRetry() {
        RetryWindow window = source.retryWindow()
        initialDelay = window.initial()
        maxDelay = window.maximum()
    }
}

class RetrySettings {
    String name
    int calls
    RetryWindow retryWindow() {
        calls++
        new RetryWindow(Duration.ofSeconds(2), Duration.ofSeconds(8))
    }
}

record RetryWindow(Duration initial, Duration maximum) {}

class RetryRoleCanvasProbe {
    static void verify() {
        def source = new RetrySettings(name: 'retry')
        def view = new RetryConfig(source)
        assert view.source.is(source) && view.name == 'retry' && source.calls == 1
        assert view.initialDelay == Duration.ofSeconds(2) && view.maxDelay == Duration.ofSeconds(8)
        assert view.note == 'draft'
        view.note = 'edited'
        assert view.note == 'edited'
        assert !view.class.methods*.name.contains('setInitialDelay')
        assert !view.class.declaredMethods*.name.contains('contributeRetry')
    }
}
