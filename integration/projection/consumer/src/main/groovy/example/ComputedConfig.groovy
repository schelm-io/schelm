// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection
import io.schelm.projection.Take

import java.time.Duration

@Projection
class ComputedConfig {
    @Donor ComputedInputs app
    @Take({ Duration.ofSeconds(app.retryDelaySeconds) }) Duration retryDelay
    @Take({ Integer.parseInt(app.portText) }) int port
    @Take({ new BigInteger(app.portText) }) BigInteger portNumber
    @Take({ app.retryDelaySeconds * 2L }) long retryBudget
    @Take({ app.portText.isBlank() }) boolean missingPort
    @Take({ 0 }) int offset
    @Take({ app.renderLabel() }) String label
    @Take({ "${app.portText}:ready".toString() }) String status
    @Take({ app.defensiveTopics() }) List<ResolvedTopic> targets
    @Project({ app.endpointForRender() }) EndpointSnapshot endpoint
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
