// SPDX-License-Identifier: Apache-2.0
package io.schelm.environment

import io.schelm.supplier.SupplierEnvironment
import io.schelm.api.PostgresFacts
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required

/**
 * Environment contract required by the Order application.
 * It specializes the reusable Operations Environment with additions required
 * only by the Order application.
 */
@DSL
class OrderEnvironment extends SupplierEnvironment {
    /** Additional database required only by the Order application. */
    @Required
    PostgresFacts auditDatabase
}
