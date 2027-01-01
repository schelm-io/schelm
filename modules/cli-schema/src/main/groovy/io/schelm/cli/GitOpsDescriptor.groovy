// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct

/** Selects the Packages and model files for a Schelm render from a GitOps checkout. */
@DSL
class GitOpsDescriptor {
    /** Stable Operations-assigned deployment instance; keep across Package upgrades and checkout moves. */
    @MandatoryInput String deploymentId

    /** Optional Maven-layout repository URL for maven: locators. */
    String repository

    /** Application Package root artifact for an independent deployment. */
    @Struct.Required PackageSelection applicationPackage

    /** Package rendering inputs; required members depend on the selected Package. */
    RenderSelection render

    /** Model inputs for this deployment. */
    @Required @Struct.Required ModelSources models

    /** Application-owned Operations requests by stage. The repository grants access. */
    Map<String, ApplicationOperationsChanges> operationsChanges
}

@DSL
class ApplicationOperationsChanges {
    @Key String stage
    List<StageOperationsFragment> fragments
    String assignments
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
