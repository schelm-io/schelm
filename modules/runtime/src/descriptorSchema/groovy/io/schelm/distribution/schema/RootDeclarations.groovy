// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/** Root roles; a Package must declare the root required by its kind. */
@DSL
class RootDeclarations {
    /** Application root, required for Application Packages. */
    RootDeclaration application
    /** Environment root, required for Operator Packages and optional for Applications. */
    RootDeclaration environment
    /** Optional concrete complete Environment definition; Application selection precedes Operator. */
    RootDeclaration environments
    /** Concrete typed base/override composition root, selected by the Application. */
    RootDeclaration overrides
}
