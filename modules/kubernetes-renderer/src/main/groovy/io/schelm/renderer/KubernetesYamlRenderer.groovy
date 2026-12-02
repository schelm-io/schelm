// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import groovy.transform.CompileStatic
import io.schelm.targets.yaml.ManifestYaml

/** Serializes one or more already projected Kubernetes resources as YAML. */
@CompileStatic
final class KubernetesYamlRenderer {
    private KubernetesYamlRenderer() {}

    static String render(KubernetesResource resource) {
        ManifestYaml.dump(resource.asDocument())
    }

    static String renderAll(Iterable<? extends KubernetesResource> resources) {
        List<Map<String, Object>> documents = []
        for (KubernetesResource resource : resources) {
            documents.add(resource.asDocument())
        }
        ManifestYaml.dumpAll(documents)
    }
}
