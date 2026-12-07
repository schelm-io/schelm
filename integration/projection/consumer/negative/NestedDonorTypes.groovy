// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.KafkaEndpoint
import childmodel.PublishedRoute
import childmodel.TopicDonor
import io.schelm.projection.*

@Projection
class NestedDonorTypes {
    @Donor TopicDonor topic
    @Donor KafkaEndpoint kafka
    @Project({ [kafka, topic, topic] }) PublishedRoute swapped
}
