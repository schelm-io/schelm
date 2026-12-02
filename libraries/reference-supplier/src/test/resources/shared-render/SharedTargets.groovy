// SPDX-License-Identifier: Apache-2.0
package example.render

import io.schelm.renderexec.RunKey
import io.schelm.renderscript.RenderScript
import io.schelm.supplier.NeutralRenderValues
import io.schelm.targets.pinned.Deployment
import io.schelm.targets.pinned.Service

final class SharedTargets {
    static final RunKey<String> WORKLOAD_IMAGE = new RunKey<>('neutral/workload-image', String)
    static final RunKey<String> TEXT = new RunKey<>('neutral/produced-text', String)
    static final RunKey<List> EXCHANGE = new RunKey<>('neutral/exchange', List)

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
