// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL

/**
 * Facts known about a PostgreSQL service supplied by Operations.
 * The current executable slice contains only its network location; later
 * versions may add product details, capabilities, database and user
 * references, and secret references.
 */
@DSL
class PostgresFacts extends DatabaseFacts {
    String host
    Integer port
}
