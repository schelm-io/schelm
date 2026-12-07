// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas
import io.schelm.projection.From

@Canvas
class AppConfig {
    @Donor Resolved resolved
    @From({ resolved.name }) String name
    @From({ resolved.database }) Database database
    @From({ resolved.topics }) @Project MessagingConfig messaging
    String localNote

    String renderLabel() {
        resolved.labelForRender()
    }
}

@Canvas
class MessagingConfig {
    @Donor private Topics topics
    @From({ topics.prefix }) String prefix
}

// Focused explicit-final control for the same transform.
@Canvas
class ExplicitFinalConfig {
    @Donor final Resolved resolved
    @From({ resolved.name }) final String name
    final String ordinaryFinal = 'ordinary'
    String localNote
}
