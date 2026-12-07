// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection
import io.schelm.projection.Take

@Projection
class AppConfig {
    @Donor Resolved resolved
    @Take({ resolved.name }) String name
    @Take({ resolved.database }) Database database
    @Project({ resolved.topics }) MessagingConfig messaging
    String localNote

    String renderLabel() {
        resolved.labelForRender()
    }
}

@Projection
class MessagingConfig {
    @Donor private Topics topics
    @Take({ topics.prefix }) String prefix
}

// Focused explicit-final control for the same transform.
@Projection
class ExplicitFinalConfig {
    @Donor final Resolved resolved
    @Take({ resolved.name }) final String name
    final String ordinaryFinal = 'ordinary'
    String localNote
}
