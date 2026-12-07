// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.TypeChecked

@TypeChecked
class ExplicitFinalWrite {
    static void rewrite(ExplicitFinalConfig value, Resolved replacement) {
        value.resolved = replacement
        value.name = 'rewritten'
    }
}
