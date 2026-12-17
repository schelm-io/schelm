// SPDX-License-Identifier: Apache-2.0
import io.schelm.targets.pinned.ConfigMap

render(ConfigMap) {
    apiVersion 'v1'
    kind 'ConfigMap'
    metadata { name 'author-settings' }
    data([mode: 'test'])
}
