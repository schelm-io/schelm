// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.From

@Canvas
class WrongMapping {
    @Donor Inputs source
    @From({ WithOwnedMapping.map(source.topics, Topic::getName) }) List<Integer> names
    @From({ WithTypedHelpers.namesOf(source.topics) }) List<Integer> namesFromHelper
}
