// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import com.fasterxml.jackson.annotation.JsonIgnore
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/** Publisher-owned anchors and the exact coordinates of the original main JAR. */
@DSL
abstract class SharedContract {
    @Key @JsonIgnore String id
    @Required @Struct.Required
    @Pattern(regexp = '[A-Za-z0-9_]+(?:[.-][A-Za-z0-9_]+)*:[A-Za-z0-9_]+(?:[.+-][A-Za-z0-9_]+)*:[A-Za-z0-9_]+(?:[.+-][A-Za-z0-9_]+)*')
    String artifact
    @Struct.Required @Size(min = 1) List<String> types

    @Validate
    void intrinsicContract() {
        assert id ==~ /[A-Za-z0-9][A-Za-z0-9._-]{0,127}/: 'Invalid shared contract ID'
        assert types.size() == types.toSet().size(): 'Duplicate shared contract anchors'
        assert types.every { it ==~ /[A-Za-z_$][A-Za-z0-9_$]*(\.[A-Za-z_$][A-Za-z0-9_$]*)+/ }: 'Invalid shared contract anchor'
    }
}
