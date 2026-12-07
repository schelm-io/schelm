// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

@Canvas
class NonListChild {
    @Donor ResolvedTopic topic
}

@Canvas
class ListSourceNotList {
    @Donor Resolved input
    @From({ input.topics }) @Project List<NonListChild> topics
    @From({ input.topics }) @Project Map<String, NonListChild> notMap
}
