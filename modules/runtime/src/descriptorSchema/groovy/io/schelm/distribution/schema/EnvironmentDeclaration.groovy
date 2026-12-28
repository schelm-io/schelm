// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Validate
import com.fasterxml.jackson.annotation.JsonInclude

@DSL
class EnvironmentDeclaration extends RootDeclaration {
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    List<String> stageOverrideMembers

    @Validate void overrideNames() {
        assert stageOverrideMembers.toSet().size() == stageOverrideMembers.size(): 'Repeated stage override member'
        assert stageOverrideMembers.every { it ==~ /[A-Za-z_$][A-Za-z0-9_$]*/ }:
            'Expected direct stage override member names'
    }
}
