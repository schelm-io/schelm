// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.TopicDonor
import io.schelm.projection.*

@Projection
class StringRoute {
    @Donor String left
    @Donor TopicDonor topic
    @Donor String right
}

@Projection
class NestedDonorCoercion {
    @Donor TopicDonor topic
    @Project({ ["${topic.physicalName}", topic, "fixed"] }) StringRoute first
    @Project({ ["fixed", topic, "${topic.physicalName}"] }) StringRoute last
}
