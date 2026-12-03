// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Validate
import jakarta.validation.constraints.Pattern

/** Exactly one renderer: a Package-owned class or the platform Script/YAML implementation. */
@DSL
class RendererDeclaration {
    @Pattern(regexp = '[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)+') String type
    @Pattern(regexp = 'lib/[A-Za-z0-9][A-Za-z0-9._+-]*\\.jar') String jar
    ScriptRendererDeclaration script

    @Validate void selection() {
        if (script != null) {
            assert type == null && jar == null: 'Script renderer cannot declare a class type or defining jar'
        } else {
            assert type != null && jar != null: 'Class renderer requires type and exact defining jar, or select script'
        }
    }
}
