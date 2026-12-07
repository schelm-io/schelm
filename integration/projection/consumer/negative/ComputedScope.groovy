// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Canvas

@Canvas
class ComputedScope {
    @Donor ComputedInputs app
    @From({ app.portText }) String label
    @From({ label.toUpperCase() }) String capturedOutput
    @From({ getLabel() }) String implicitReceiver
    @From({ app.configuredTopics.findAll { label } }) List<ResolvedTopic> filtered
    @From({ app.portText = '0' }) String assignment
    @From({ app.@portText }) String backingField
}
