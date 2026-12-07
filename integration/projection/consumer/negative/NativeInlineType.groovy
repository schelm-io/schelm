// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class NativeInlineType {
    @Donor Inputs source
    @Project(value = { source.topics }, values = true, each = { it.nmae }) List<String> misspelled
    @Project(value = { source.topics }, values = true, each = { it.name }) List<Integer> incorrect
}
