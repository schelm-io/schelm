// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/** Ordered concrete target class names with a shared defining artifact. */
@DSL
class TargetDeclaration {
    /** Exact lib member defining every declared target type. */
    @Required @Struct.Required @Pattern(regexp = 'lib/[A-Za-z0-9][A-Za-z0-9._+-]*\\.jar') String jar
    /** Nonempty unique fully qualified class names; these remain Strings. */
    @Struct.Required @Size(min = 1) List<String> types

    @Validate
    void intrinsicContract() {
        assert types.size() == types.toSet().size(): 'Duplicate target types'
        assert types.every { it ==~ /[A-Za-z_$][A-Za-z0-9_$]*(?:\.[A-Za-z_$][A-Za-z0-9_$]*)+/ }: 'Invalid target type'
    }
}
