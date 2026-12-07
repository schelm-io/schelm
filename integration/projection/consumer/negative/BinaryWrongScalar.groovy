// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.PublishedTopic
import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

@Canvas
class BinaryWrongScalar {
    @Donor Resolved source
    @From({ source.database }) @Project PublishedTopic child
}
