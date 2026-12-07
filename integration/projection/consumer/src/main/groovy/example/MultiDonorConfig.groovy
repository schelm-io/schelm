// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection
import io.schelm.projection.Take

@Projection
class MultiDonorConfig {
    @Donor EnvironmentInput environment
    @Donor ApplicationInput application
    @Donor KafkaEndpoint kafka

    @Take({ application.name + '@' + environment.region + '/' + kafka.host }) String label
    @Project({ [environment.audit, application.primary] }) TopicPair audit
    @Project({ [application.primary, kafka, environment.audit] }) PublishedRoute route
    @Project({ [environment.audit, kafka, application.primary] }) PublishedRoute reverseRoute
}

@Projection
class TopicPair {
    @Donor TopicDonor sink
    @Donor TopicDonor source
    @Take({ source.physicalName + '->' + sink.physicalName }) String address
}

class ApplicationInput {
    String name
    TopicDonor primary
}

class EnvironmentInput {
    String region
    TopicDonor audit
}
