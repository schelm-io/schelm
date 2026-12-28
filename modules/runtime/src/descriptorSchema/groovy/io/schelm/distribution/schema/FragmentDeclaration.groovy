// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.*
import com.fasterxml.jackson.annotation.JsonIgnore

@DSL
class FragmentDeclaration extends TypeDeclaration {
    @Key @JsonIgnore String alias
    @Required @Struct.Required String role

    @Validate void fragmentContract() {
        assert alias ==~ /[A-Za-z][A-Za-z0-9_-]*/: 'Expected fragment alias'
        assert role in ['fact', 'group']: 'Expected fact or group fragment role'
        assert schemas.contains(type + '.schema.json'): 'Fragment must declare its generated root schema'
    }

    boolean keyedBody() { schemas.contains(type + '.builder-body.schema.json') }

    String authoringSchema() { type + (keyedBody() ? '.builder-body.schema.json' : '.schema.json') }
}
