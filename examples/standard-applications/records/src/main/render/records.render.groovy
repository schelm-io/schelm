// SPDX-License-Identifier: Apache-2.0
import io.schelm.manifests.kubernetes.configuration.ConfigMap

def serviceName = model.serviceName
def applicationVersion = model.version
def connectorVersion = model.connector.version

render(ConfigMap) {
    metadata { name serviceName }
    data 'applicationVersion', applicationVersion
    data 'connectorVersion', connectorVersion
}
