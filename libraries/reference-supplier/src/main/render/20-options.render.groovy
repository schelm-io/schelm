// SPDX-License-Identifier: Apache-2.0
import io.schelm.manifests.kubernetes.configuration.ConfigMap

if (model.optionalOutput?.enabled) {
    String value = model.optionalOutput.value
    if (value == null || value.isBlank())
        throw new IllegalArgumentException('Enabled Supplier optional output requires value')
    String resourceName = metadata.id + '-optional'
    render(ConfigMap) {
        apiVersion 'v1'; kind 'ConfigMap'
        metadata { name resourceName }
        data([OPTIONAL_VALUE: value])
    }
}
