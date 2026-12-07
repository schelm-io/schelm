// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.Take

@Canvas
class WrongMapping {
    @Donor Inputs source
    @Take({ WithOwnedMapping.map(source.topics, Topic::getName) }) List<Integer> names
    @Take({ WithTypedHelpers.namesOf(source.topics) }) List<Integer> namesFromHelper
}
