// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import io.schelm.distribution.DescriptorPaths
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/** Authoritative Script/helper selection relative to the fixed outer render directory. */
@DSL
class ScriptDeclaration {
    /** Fixed directory; archived private JAR renderer text is forbidden. */
    @Required @Struct.Required @Pattern(regexp = 'render') String directory
    /** Nonempty ordered executable renderer entry paths. */
    @Struct.Required @Size(min = 1) List<String> entries
    /** Ordered helper paths, disjoint from entries. */
    List<String> helpers

    @Validate
    void intrinsicContract() {
        DescriptorPaths.unique(entries + helpers)
        assert entries.every { it.endsWith('.render.groovy') }: 'Invalid Script entry'
        assert helpers.every { it.endsWith('.groovy') && !it.endsWith('.render.groovy') }: 'Invalid Script helper'
        assert (entries + helpers).every { it ==~ /[A-Za-z0-9_-]+(?:\/[A-Za-z0-9_-]+)*(?:\.[A-Za-z0-9_-]+)+/ }:
            'Invalid declared Script/helper path'
    }
}
