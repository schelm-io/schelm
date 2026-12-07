// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Take
import io.schelm.projection.Projection

@Projection
class ComputedScope {
    @Donor ComputedInputs app
    @Take({ app.portText }) String label
    @Take({ label.toUpperCase() }) String capturedOutput
    @Take({ getLabel() }) String implicitReceiver
    @Take({ app.configuredTopics.findAll { it.physicalName } }) List<ResolvedTopic> filtered
    @Take({ app.portText = '0' }) String assignment
    @Take({ app.@portText }) String backingField
}
