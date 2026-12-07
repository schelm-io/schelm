// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.TypeChecked
import io.schelm.projection.Donor
import io.schelm.projection.Projection
import io.schelm.projection.Take

@TypeChecked
@Projection
class ClassCheckedCoercion {
    @Donor Resolved resolved
    @Take({ resolved.database }) String databaseText
}
