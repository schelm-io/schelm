// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/** Contracts supplied outside this product, never dependencies to resolve at runtime. */
@DSL
class ProvidedRequirements {
    /** Exact Operator identity required by this Application. */
    @Required @Struct.Required OperatorRequirement operator
}
