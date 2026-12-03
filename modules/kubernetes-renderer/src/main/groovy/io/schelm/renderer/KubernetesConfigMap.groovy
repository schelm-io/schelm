// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import groovy.transform.CompileStatic

/** Minimal typed target used to evaluate the first ScHelm render boundary. */
@CompileStatic
final class KubernetesConfigMap implements KubernetesResource {
    final String name
    final Map<String, String> data

    KubernetesConfigMap(String name, Map<String, String> data) {
        this.name = name
        this.data = Collections.unmodifiableMap(new LinkedHashMap<>(data))
    }

    /** Returns the Kubernetes document shape consumed by the YAML renderer. */
    Map<String, Object> asDocument() {
        [
            apiVersion: 'v1',
            kind: 'ConfigMap',
            metadata: [name: name],
            data: data
        ] as LinkedHashMap<String, Object>
    }
}
