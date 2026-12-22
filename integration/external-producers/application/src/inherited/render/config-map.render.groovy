// SPDX-License-Identifier: Apache-2.0
import io.schelm.manifests.kubernetes.configuration.ConfigMap

render(ConfigMap) {
    metadata { name 'author-settings' }
    data([mode: 'test'])
}
