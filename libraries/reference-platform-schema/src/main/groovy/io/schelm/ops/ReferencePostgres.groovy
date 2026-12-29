// SPDX-License-Identifier: Apache-2.0
package io.schelm.ops

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Struct
import io.schelm.api.PostgresFacts
import io.schelm.binding.Provides
import jakarta.validation.constraints.NotEmpty

/** A PostgreSQL inventory original with operator-authored publication keys. */
@DSL
@Provides(type = PostgresFacts, from = 'keys')
class ReferencePostgres extends PostgresFacts {
    @Struct.Required @NotEmpty List<String> keys
    String description
}
