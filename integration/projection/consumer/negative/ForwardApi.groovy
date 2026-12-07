// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.TypeChecked

@TypeChecked
class ForwardApi {
    static void misuse(WrappedDelivery view, Database wrongArgument) {
        view.label = 'unsupported write'
        view.describe(wrongArgument)
    }
}
