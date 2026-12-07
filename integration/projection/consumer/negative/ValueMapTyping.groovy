// SPDX-License-Identifier: Apache-2.0
package playground

import io.schelm.projection.Donor
import io.schelm.projection.ProjectValues
import io.schelm.projection.Canvas

@Canvas
class ValueMapTyping {
    @Donor Catalog source
    @ProjectValues(value = { source.byKey }, each = { it.phsyicalName }) Map<CatalogKey, String> badMember
    @ProjectValues(value = { source.byKey }, each = { it.physicalName }) Map<CatalogKey, Integer> badResult
    @ProjectValues(value = { source.byKey }, each = { it.physicalName }) Map<String, String> badKey
}
