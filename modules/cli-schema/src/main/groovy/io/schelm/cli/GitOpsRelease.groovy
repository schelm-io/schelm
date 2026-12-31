// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.Struct

/** Git-owned selection of finished Application Packages at one literal release version. */
@DSL
class GitOpsRelease {
    @MandatoryInput String version
    String repository

    @Struct.Required
    Map<String, ReleaseApplication> members
}

@DSL
class ReleaseApplication {
    @Key String deployment
    @MandatoryInput String id
    String module
    String location
}
