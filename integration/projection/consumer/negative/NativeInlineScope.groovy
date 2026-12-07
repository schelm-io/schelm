// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class NativeInlineScope {
    @Donor Inputs source
    String ordinary = 'outside donor scope'
    @Project(value = { source.topics }, values = true, each = { ordinary }) List<String> values
}
