// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

@Canvas
class NativeInlineType {
    @Donor Inputs source
    @From({ source.topics }) @Project({ it.nmae }) List<String> misspelled
    @From({ source.topics }) @Project({ it.name }) List<Integer> incorrect
}
