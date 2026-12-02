// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.*
import com.fasterxml.jackson.annotation.JsonIgnore

/** Application-owned named checkout data; attachment is the same-named direct LINK. */
@DSL
class InputDeclaration extends TypeDeclaration {
    @Key @JsonIgnore String name
    @Struct.Required Boolean required

    @Validate void inputContract() {
        assert name ==~ /[A-Za-z_$][A-Za-z0-9_$]*/ : 'Input name must be a direct member identifier'
        assert name != 'environment' : 'environment is reserved context'
        assert required != null : 'Input requiredness must be Boolean'
        assert schemas.contains(type + '.schema.json') : 'Input must declare its root authoring schema'
    }
}
