// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.TypeChecked

import io.schelm.projection.Donor
import io.schelm.projection.Canvas
import io.schelm.projection.Take

@TypeChecked
@Canvas
class InternalFinalWrite {
    @Donor Resolved resolved
    @Take({ resolved.name }) String name

    void rewrite(Resolved replacement) {
        this.resolved = replacement
        this.name = 'rewritten'
    }
}
