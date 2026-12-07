// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas
import io.schelm.projection.From

@Canvas
class MultiDonorConfig {
    @Donor EnvironmentInput environment
    @Donor ApplicationInput application
    @Donor KafkaEndpoint kafka

    @From({ application.name + '@' + environment.region + '/' + kafka.host }) String label
    @From({ [environment.audit, application.primary] }) @Project TopicPair audit
    @From({ [application.primary, kafka, environment.audit] }) @Project PublishedRoute route
    @From({ [environment.audit, kafka, application.primary] }) @Project PublishedRoute reverseRoute
}

@Canvas
class TopicPair {
    @Donor TopicDonor sink
    @Donor TopicDonor source
    @From({ source.physicalName + '->' + sink.physicalName }) String address
}

class ApplicationInput {
    String name
    TopicDonor primary
}

class EnvironmentInput {
    String region
    TopicDonor audit
}
