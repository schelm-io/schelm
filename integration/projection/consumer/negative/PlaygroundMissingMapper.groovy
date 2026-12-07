// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.From

@Canvas
class MissingMapper {
    @Donor Inputs source
    @From({ WithOwnedMapping.map(source.topics, Topic::getNmae) }) List<String> names
}
