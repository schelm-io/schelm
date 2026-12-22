// SPDX-License-Identifier: Apache-2.0
import groovy.transform.CompileStatic
import io.schelm.manifests.base.metadata.ObjectMeta
import example.supplier.SupplierDeployment
import example.supplier.SupplierDeploymentSpec
import io.schelm.targets.TargetWire
import io.schelm.manifests.kubernetes.workload.Deployment

Map<String, String> identity = [app: 'inventory']

String truststoreName = 'shared-truststore'
String credentialsName = 'worker-credentials'
Closure pod = {
    containers {
        container {
            name 'gateway'
            image 'example/inventory-gateway:1'
            volumeMounts {
                volumeMount {
                    name truststoreName
                    mountPath '/etc/ssl/certs'
                }
            }
        }
        container {
            name 'worker'
            image 'example/inventory-worker:1'
            volumeMounts {
                volumeMount {
                    name truststoreName
                    mountPath '/opt/app/truststore'
                }
                volumeMount {
                    name credentialsName
                    mountPath '/opt/app/credentials'
                    readOnly true
                }
            }
        }
    }
    volumes {
        volume { name truststoreName; configMap { name 'platform-ca' } }
        volume { name credentialsName; secret { secretName 'inventory-worker' } }
        volume { name truststoreName; configMap { name 'platform-ca' } }
    }
}

SupplierDeployment target = render(SupplierDeployment) {
    metadata { name 'inventory'; emptyAnnotations() }
    matchWorkload(identity) {
        startAtZero()
        paused false
        template {
            spec(pod)
        }
    }
}

assert target.class.is(SupplierDeployment)
assert target.spec.class.is(SupplierDeploymentSpec)
assert SupplierDeployment.Create.modelType.is(SupplierDeployment)
assert target.class.protectionDomain.codeSource.location != Deployment.protectionDomain.codeSource.location

Deployment base = Deployment.Create.With {
    metadata { name 'inventory'; emptyAnnotations() }
    spec {
        replicas 0
        paused false
        matchPodLabels(identity)
        template {
            spec(pod)
        }
    }
}
assert target.spec.template.spec.volumes*.name == [truststoreName, credentialsName, truststoreName]
assert !target.spec.template.spec.volumes[0].is(target.spec.template.spec.volumes[2])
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
