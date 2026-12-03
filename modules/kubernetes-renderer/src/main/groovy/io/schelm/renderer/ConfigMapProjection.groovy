// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import groovy.transform.CompileStatic

/** Platform renderer entry point for already prepared ConfigMap data. */
@CompileStatic
final class ConfigMapProjection {
    private ConfigMapProjection() {}

    static String runtimeName(String applicationId) { "${applicationId}-runtime".toString() }

    static KubernetesConfigMap from(String configMapName, Map<String, String> data) {
        new KubernetesConfigMap(configMapName, data)
    }
}
