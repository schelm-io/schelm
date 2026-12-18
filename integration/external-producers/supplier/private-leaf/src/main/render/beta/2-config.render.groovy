// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderscript.Requires
import io.schelm.manifests.kubernetes.configuration.ConfigMap

@Requires('private-leaf/message') String message
render(ConfigMap) {
    apiVersion 'v1'; kind 'ConfigMap'
    metadata { name 'beta' }
    data([message: message])
}
