// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.From
import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Canvas

@Canvas
class ProjectHelper {
    @Donor Inputs source
    @From({ WithTypedHelpers.namesOf(source.topics) }) @Project List<String> names
}
