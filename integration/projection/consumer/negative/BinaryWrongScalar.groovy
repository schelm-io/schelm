// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.PublishedTopic
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class BinaryWrongScalar {
    @Donor Resolved source
    @Project({ source.database }) PublishedTopic child
}
