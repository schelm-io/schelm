// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.TypeChecked
import java.time.Duration

@TypeChecked
class ContributionApi {
    static void change(RetryProjection value) {
        value.initialDelay = Duration.ZERO
        value.maxDelay = Duration.ZERO
        value.contributeRetry()
    }
}
