// SPDX-License-Identifier: Apache-2.0
package example.supplier

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Required

/** Reusable Supplier Schema, embedded through an ordinary producer dependency. */
@DSL class Settings {
    @Struct.Required @Required String image

    /** Spring application configuration: data, with literal keys and no type guessing. */
    @Struct.RawData Map<String, Object> springConfig = [:]
}
