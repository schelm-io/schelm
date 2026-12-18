// SPDX-License-Identifier: Apache-2.0
import groovy.transform.CompileStatic
import io.schelm.manifests.base.metadata.ObjectMeta
import example.supplier.SupplierDeployment
import example.supplier.SupplierDeploymentSpec
import io.schelm.targets.TargetWire
import io.schelm.manifests.kubernetes.workload.Deployment

Map<String, String> identity = [app: 'inventory']
SupplierDeployment target = render(SupplierDeployment) {
    apiVersion 'apps/v1'
    kind 'Deployment'
    metadata { name 'inventory'; emptyAnnotations() }
    matchWorkload(identity) {
        startAtZero()
        paused false
        template {
            spec { containers { container { name 'app'; image 'example/inventory:1' } } }
        }
    }
}

assert target.class.is(SupplierDeployment)
assert target.spec.class.is(SupplierDeploymentSpec)
assert SupplierDeployment.Create.modelType.is(SupplierDeployment)
assert target.class.protectionDomain.codeSource.location != Deployment.protectionDomain.codeSource.location

Deployment base = Deployment.Create.With {
    apiVersion 'apps/v1'
    kind 'Deployment'
    metadata { name 'inventory'; emptyAnnotations() }
    spec {
        replicas 0
        paused false
        matchPodLabels(identity)
        template {
            spec { containers { container { name 'app'; image 'example/inventory:1' } } }
        }
    }
}
assert target.metadata.class.is(ObjectMeta)
assert base.metadata.class.is(ObjectMeta)
assert TargetWire.document(target) == TargetWire.document(base)

@CompileStatic
static SupplierDeployment typedCanary(Map<String, String> identity) {
    SupplierDeployment.Create.With {
        matchWorkload(identity) { startAtZero() }
    }
}

assert typedCanary(identity).spec.replicas == 0
