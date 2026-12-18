// SPDX-License-Identifier: Apache-2.0
package example.render

import io.schelm.renderscript.RenderScript
import io.schelm.supplier.NeutralRenderValues
import io.schelm.manifests.kubernetes.workload.Deployment
import io.schelm.manifests.kubernetes.networking.Service

final class SharedTargets {

    static void workload(RenderScript script, NeutralRenderValues config, int replicaCount, String imageName) {
        String resourceName = config.configMapName + '-app'
        script.render(Deployment) {
            apiVersion 'apps/v1'; kind 'Deployment'
            metadata { name resourceName }
            spec {
                replicas replicaCount
                selector { matchLabel 'app', resourceName }
                template {
                    metadata {
                        label 'app', resourceName
                    }
                    spec {
                        volumes { volume { name 'config'; configMap { name config.configMapName } } }
                        containers { container {
                            name 'app'; image imageName
                            env { entry { name 'CONFIG_HASH'; value config.configHash } }
                        } }
                    }
                }
            }
        }
    }

    static void network(RenderScript script, NeutralRenderValues config) {
        String resourceName = config.configMapName + '-app'
        script.render(Service) {
            apiVersion 'v1'; kind 'Service'; metadata { name resourceName }
            spec {
                selectorEntry 'app', resourceName
                ports { port { name 'http'; port 80; targetPort 8080 } }
            }
        }
    }
}
