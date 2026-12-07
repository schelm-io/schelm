// SPDX-License-Identifier: Apache-2.0
package childmodel

import io.schelm.projection.Donor
import io.schelm.projection.Projection
import io.schelm.projection.Take

@Projection
class PublishedRoute {
    @Donor TopicDonor destination
    @Donor KafkaEndpoint kafka
    @Donor TopicDonor origin

    @Take({ kafka.host + '/' + origin.physicalName + ':' + destination.physicalName }) String address
}

class KafkaEndpoint {
    String host
}
