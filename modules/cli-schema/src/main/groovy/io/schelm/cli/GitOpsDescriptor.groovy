// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate

/** Selects the Packages and model files for a Schelm render from a GitOps checkout. */
@DSL
class GitOpsDescriptor {
    /** Stable Operations-assigned deployment instance; keep across Package upgrades and checkout moves. */
    @MandatoryInput String deploymentId

    /** Optional Maven-layout repository URL for maven: locators. */
    String repository

    /** Application Package root artifact. */
    @Required @Struct.Required PackageSelection applicationPackage

    /** Standalone Operations project file relative to the checkout. */
    String operationsProject

    /** Same Operations project model, embedded for a single deployment. */
    OperationsProject operations

    /** Select a profile from the Operations project. */
    String operatorProfile = 'default'

    /** Package rendering inputs; required members depend on the selected Package. */
    RenderSelection render

    /** Model inputs for this deployment. */
    @Required @Struct.Required ModelSources models

    @Validate
    void operationsSelection() {
        assert (operations == null) != (operationsProject == null):
            'Select exactly one of operations or operationsProject'
        assert operatorProfile ==~ /[A-Za-z0-9][A-Za-z0-9_-]{0,127}/: 'Invalid Operator profile name'
    }
}

/** Selects a finished product independently of its retrieval location. */
@DSL
class PackageSelection {
    /** Package ID declared by the artifact. */
    @MandatoryInput
    String id

    /** Package version declared by the artifact. */
    @MandatoryInput
    String version

    /** Local path, file/HTTP(S) URL, or maven:group:artifact:version locator. */
    @MandatoryInput
    String location
}

/** File paths are resolved relative to the checkout root. */
@DSL
class ModelSources {
    /** Explicit files for Application Package-owned typed declarations. */
    Map<String, String> inputs
    /** Application input loaded with the selected Environment. */
    @MandatoryInput
    String application

    /** Optional deployment-specific Fact assignment document for each stage. */
    Map<String, String> factAssignments
}

/** Explicit rendering inputs. Packages validate the inputs they require. */
@DSL
class RenderSelection {
    /** Operations-supplied effective namespace for resources omitting metadata.namespace. */
    String defaultNamespace
    /** Optional directory replacing the Package's declared Script/helper bytes. */
    String inputs
    /** Optional checkout-relative directory reserved for this deployment's published output. */
    String output
}
