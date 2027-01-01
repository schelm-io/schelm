// SPDX-License-Identifier: Apache-2.0
import io.schelm.manifests.kubernetes.configuration.ConfigMap

render(ConfigMap) {
    metadata { name model.serviceName }
    data 'applicationVersion', model.version
    data 'connectorVersion', model.connector.version
}
