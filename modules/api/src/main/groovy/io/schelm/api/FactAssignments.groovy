// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.Validate

/** Operations names the Fact for each scoped semantic requirement of a Package. */
@DSL
class FactAssignments {
    @Key String applicationId
    Map<String, String> roles

    @Validate
    void assignmentSyntax() {
        assert roles.every { role, fact ->
            (role ==~ /[A-Za-z0-9][A-Za-z0-9_-]*(\.[A-Za-z0-9][A-Za-z0-9_-]*)*/) && fact && !fact.isBlank()
        }: 'Fact assignments require qualified role segments and nonblank Fact names'
    }
}
