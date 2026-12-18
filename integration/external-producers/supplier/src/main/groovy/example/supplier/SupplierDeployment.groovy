// SPDX-License-Identifier: Apache-2.0
package example.supplier

import com.blackbuild.klum.ast.Builder
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.DelegatesToBuilder
import io.schelm.targets.PresenceState
import io.schelm.targets.TargetResource
import io.schelm.manifests.kubernetes.workload.Deployment

@DSL
@TargetResource(scope = TargetResource.Scope.NAMESPACED, apiVersion = 'apps/v1', kind = 'Deployment',
    schemaSha256 = '483500149ee52ce5753d75f5639101d985bb4f5e902cc05b1ba7627465d62446')
class SupplierDeployment extends Deployment {
    @Builder.Method
    void matchWorkload(Map<String, String> identity,
                       @DelegatesToBuilder(SupplierDeploymentSpec) Closure<?> body) {
        def workload = specSlot(SupplierDeploymentSpec, body)
        workload.selector { matchLabels identity }
        workload.template { metadata { labels identity } }
        specPresence = PresenceState.VALUE
    }
}
