// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.Take

@Canvas
class MissingMapper {
    @Donor Inputs source
    @Take({ WithOwnedMapping.map(source.topics, Topic::getNmae) }) List<String> names
}
