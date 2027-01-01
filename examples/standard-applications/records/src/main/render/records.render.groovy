// SPDX-License-Identifier: Apache-2.0
import io.schelm.manifests.kubernetes.configuration.ConfigMap

def serviceName = model.serviceName
def applicationVersion = model.version
def connectorVersion = model.connector.version
def resourceNamespace = model.resourceNamespace
def zone = environment.platform.zone

render(ConfigMap) {
    metadata {
        name serviceName
        if (resourceNamespace != null) namespace resourceNamespace
    }
    data([applicationVersion: applicationVersion, connectorVersion: connectorVersion, zone: zone])
}
