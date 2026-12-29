// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import com.fasterxml.jackson.annotation.JsonInclude
import jakarta.validation.constraints.Pattern

/** Explicit opt-in to a Package-owned joint preparer or independent inputs only. */
@DSL
class PreparationDeclaration {
    @Required @Struct.Required PreparationMode mode
    @Pattern(regexp = '[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)+') String type
    @Pattern(regexp = 'lib/[A-Za-z0-9][A-Za-z0-9._+-]*\\.jar') String jar
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<PreparationView> views

    @Validate void selection() {
        if (mode == PreparationMode.JOINT) {
            assert type != null && jar != null: 'Joint preparation requires type and exact defining jar'
            assert views.size() == views*.mount.toSet().size(): 'Duplicate preparation view mount'
        } else {
            assert type == null && jar == null && views.isEmpty(): 'Trivial preparation cannot declare type, defining jar or views'
        }
    }
}
