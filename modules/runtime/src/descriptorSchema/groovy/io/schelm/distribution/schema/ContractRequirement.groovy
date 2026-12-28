// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import jakarta.validation.constraints.Pattern

/** Bytes selected by the Application's compiler. */
@DSL
class ContractRequirement extends SharedContract {
    @Required @Struct.Required @Pattern(regexp = '[a-f0-9]{64}') String sha256
}
