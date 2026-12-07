// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas
import io.schelm.projection.From

import java.time.Duration

@Canvas
class ComputedConfig {
    @Donor ComputedInputs app
    @From({ Duration.ofSeconds(app.retryDelaySeconds) }) Duration retryDelay
    @From({ Integer.parseInt(app.portText) }) int port
    @From({ new BigInteger(app.portText) }) BigInteger portNumber
    @From({ app.retryDelaySeconds * 2L }) long retryBudget
    @From({ app.portText.isBlank() }) boolean missingPort
    @From({ 0 }) int offset
    @From({ app.renderLabel() }) String label
    @From({ "${app.portText}:ready".toString() }) String status
    @From({ app.defensiveTopics() }) List<ResolvedTopic> targets
    @From({ app.endpointForRender() }) @Project EndpointSnapshot endpoint
}

class ComputedInputs {
    long retryDelaySeconds
    String portText
    LiveEndpoint endpoint
    List<ResolvedTopic> configuredTopics
    List<ResolvedTopic> lastReturnedTopics

    String renderLabel() { 'configured-' + portText }

    LiveEndpoint endpointForRender() { endpoint }

    List<ResolvedTopic> defensiveTopics() {
        lastReturnedTopics = new ArrayList<>(configuredTopics)
        lastReturnedTopics
    }
}
