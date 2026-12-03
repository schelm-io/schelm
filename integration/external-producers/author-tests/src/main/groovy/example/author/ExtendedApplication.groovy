// SPDX-License-Identifier: Apache-2.0
package example.author

import com.blackbuild.klum.ast.DSL
import io.schelm.supplier.NeutralApplication

/** Application-owned extension of the Supplier's actual semantic contract. */
@DSL class ExtendedApplication extends NeutralApplication {
    String serviceLabel = 'external'
}
