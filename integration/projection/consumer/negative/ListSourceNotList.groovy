// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class NonListChild {
    @Donor ResolvedTopic topic
}

@Projection
class ListSourceNotList {
    @Donor Resolved input
    @Project({ input.topics }) List<NonListChild> topics
    @Project({ input.topics }) Map<String, NonListChild> notMap
}
