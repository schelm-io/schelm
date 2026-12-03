// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.EnvironmentProvider
import io.schelm.api.PackageMetadata
import io.schelm.renderer.RenderOutput

/** A Package completes its Environments and returns content with deferred artifact formation and required checks. */
interface ApplicationPackageRenderer {

    RenderOutput render(PackageMetadata metadata, Environment environment, Application application,
                            PackageRenderContext context)
}
