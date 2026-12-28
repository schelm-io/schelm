// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import jakarta.validation.constraints.NotBlank

/** Effective platform location available for application configuration. */
@DSL
class PlatformFacts extends Fact {
    @NotBlank String zone
}
