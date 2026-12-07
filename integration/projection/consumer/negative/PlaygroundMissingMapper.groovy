// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Projection
import io.schelm.projection.Take

@Projection
class MissingMapper {
    @Donor Inputs source
    @Take({ WithOwnedMapping.map(source.topics, Topic::getNmae) }) List<String> names
}
