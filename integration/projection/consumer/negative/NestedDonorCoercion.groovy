// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.TopicDonor
import io.schelm.projection.*

@Canvas
class StringRoute {
    @Donor String left
    @Donor TopicDonor topic
    @Donor String right
}

@Canvas
class NestedDonorCoercion {
    @Donor TopicDonor topic
    @From({ ["${topic.physicalName}", topic, "fixed"] }) @Project StringRoute first
    @From({ ["fixed", topic, "${topic.physicalName}"] }) @Project StringRoute last
}
