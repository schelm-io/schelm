// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Canvas
import io.schelm.projection.Donor

@Canvas(from = { topic.route })
class NonDonorDefault {
    @Donor TopicSettings topic
    String name
}
