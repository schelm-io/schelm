// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.TypeChecked
import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.Take

@TypeChecked
@Canvas
class ClassCheckedCoercion {
    @Donor Resolved resolved
    @Take({ resolved.database }) String databaseText
}
