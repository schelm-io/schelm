// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.DSL

/** Root roles; a Package must declare the root required by its kind. */
@DSL
class RootDeclarations {
    /** Application root, required for Application Packages. */
    RootDeclaration application
    /** Complete stage Environment root, owned by the Operator. */
    RootDeclaration environment
}
