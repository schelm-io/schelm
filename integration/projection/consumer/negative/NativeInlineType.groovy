// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class NativeInlineType {
    @Donor Inputs source
    @Project({ source.topics.collect { it.nmae } }) List<String> misspelled
    @Project({ source.topics.collect { it.name } }) List<Integer> incorrect
}
