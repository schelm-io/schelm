// SPDX-License-Identifier: Apache-2.0
package childmodel

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.Take

@Canvas
class PublishedRoute {
    @Donor TopicDonor destination
    @Donor KafkaEndpoint kafka
    @Donor TopicDonor origin

    @Take({ kafka.host + '/' + origin.physicalName + ':' + destination.physicalName }) String address
}

class KafkaEndpoint {
    String host
}
