// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import jakarta.validation.constraints.Size

/** Project-owned Package profiles and the complete Environment file for each explicit stage. */
@DSL
class OperationsProject {
    String repository

    @Struct.Required @Size(min = 1)
    Map<String, OperatorProfile> operatorProfiles

    /** Without an explicit stage table, use environments/<stage>.yaml. */
    Map<String, OperationsStage> stages
}

@DSL
class OperatorProfile {
    @Key String name

    @Required @Struct.Required @Struct.Name('package')
    PackageSelection selection

    @Validate
    void profileName() { assert name ==~ /[A-Za-z0-9][A-Za-z0-9_-]{0,127}/ }
}

@DSL
class OperationsStage {
    @Key String name

    @MandatoryInput String environment

    @Validate
    void stageName() { assert name ==~ /[A-Za-z0-9][A-Za-z0-9_-]{0,127}/ }
}
