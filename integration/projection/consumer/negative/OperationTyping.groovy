// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Project
import io.schelm.projection.Projection

@Projection
class OperationTyping {
    @Donor Catalog source
    @From({ source.topics }) @Project({ it.nmae }) List<String> wrongMember
    @From({ source.byKey }) @Project({ it.physicalName }) Map<CatalogKey, Integer> wrongMapValue
}
