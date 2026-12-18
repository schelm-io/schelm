// SPDX-License-Identifier: Apache-2.0
import io.schelm.manifests.kubernetes.ConfigMap

render(ConfigMap) {
    apiVersion 'v1'
    kind 'ConfigMap'
    metadata { name 'author-settings' }
    data([mode: 'test'])
}
