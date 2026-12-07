// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import io.schelm.projection.*

@Canvas
class NestedDonorTypes {
    @Donor TopicDonor topic
    @Donor KafkaEndpoint kafka
    @From({ [kafka, topic, topic] }) @Project PublishedRoute swapped
}
