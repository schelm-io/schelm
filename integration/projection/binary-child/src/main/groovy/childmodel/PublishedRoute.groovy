// SPDX-License-Identifier: Apache-2.0
package childmodel

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.From

@Canvas
class PublishedRoute {
    @Donor TopicDonor destination
    @Donor KafkaEndpoint kafka
    @Donor TopicDonor origin

    @From({ kafka.host + '/' + origin.physicalName + ':' + destination.physicalName }) String address
}

class KafkaEndpoint {
    String host
}
