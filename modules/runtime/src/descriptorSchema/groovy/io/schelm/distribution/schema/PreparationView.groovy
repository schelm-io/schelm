// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import jakarta.validation.constraints.Pattern

/** One occurrence of a compiled view over an independently completed Application Model. */
@DSL
class PreparationView {
    @Required @Struct.Required @Pattern(regexp = '[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)+') String type
    @Required @Struct.Required @Pattern(regexp = 'lib/[A-Za-z0-9][A-Za-z0-9._+-]*\\.jar') String jar
    @Pattern(regexp = '[A-Za-z0-9][A-Za-z0-9_-]*') String mount
    @Pattern(regexp = '[A-Za-z_$][A-Za-z0-9_$]{0,127}') String sourceMember
}
