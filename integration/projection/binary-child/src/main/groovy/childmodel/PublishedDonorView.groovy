// SPDX-License-Identifier: Apache-2.0
package childmodel

import io.schelm.projection.Canvas

@Canvas
class PublishedDonorView {
    @PublishedDonorMarkers.Input(contract = TopicDonor, tags = ['published'])
    TopicDonor topic
}
