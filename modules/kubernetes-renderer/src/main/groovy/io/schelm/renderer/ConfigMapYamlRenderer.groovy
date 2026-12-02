// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import groovy.transform.CompileStatic
/** Serializes the typed ConfigMap target without reading ScHelm source models. */
@CompileStatic
final class ConfigMapYamlRenderer {
    private ConfigMapYamlRenderer() {}

    static String render(KubernetesConfigMap configMap) {
        KubernetesYamlRenderer.render(configMap)
    }
}
