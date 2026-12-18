// SPDX-License-Identifier: Apache-2.0
package example.targets

import com.blackbuild.klum.ast.DSL
import io.schelm.targets.TargetResource
import io.schelm.manifests.kubernetes.workload.Deployment

@DSL
@TargetResource(scope = TargetResource.Scope.NAMESPACED, apiVersion = 'apps/v1', kind = 'Deployment',
    schemaSha256 = '483500149ee52ce5753d75f5639101d985bb4f5e902cc05b1ba7627465d62446')
class ProjectDeployment extends Deployment {}
