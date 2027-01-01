// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import jakarta.validation.constraints.Pattern

/** Exact member carrying the Operations Package's original contract artifact. */
@DSL
class ContractOffer extends SharedContract {
    @Required @Struct.Required @Pattern(regexp = 'lib/[A-Za-z0-9][A-Za-z0-9._+-]*\\.jar') String jar
}
