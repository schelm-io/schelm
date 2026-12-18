// SPDX-License-Identifier: Apache-2.0
package example.supplier

import com.blackbuild.klum.ast.Builder
import com.blackbuild.klum.ast.DSL
import io.schelm.manifests.kubernetes.workload.DeploymentSpec

@DSL
class SupplierDeploymentSpec extends DeploymentSpec {
    @Builder.Method void startAtZero() {
        replicas 0
    }
}
