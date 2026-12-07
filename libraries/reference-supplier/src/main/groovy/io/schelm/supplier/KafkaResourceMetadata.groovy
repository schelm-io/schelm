// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import groovy.transform.CompileStatic

@CompileStatic
final class KafkaResourceMetadata {
    final Map<String, String> labels
    final Map<String, String> annotations

    KafkaResourceMetadata(Map<String, String> commonLabels, Map<String, String> commonAnnotations, String cluster,
                          Map<String, String> resourceLabels = [:], Map<String, String> resourceAnnotations = [:]) {
        Map<String, String> resolvedLabels = new LinkedHashMap<>(commonLabels)
        resolvedLabels.putAll(resourceLabels)
        resolvedLabels.put('strimzi.io/cluster', cluster)
        Map<String, String> resolvedAnnotations = new LinkedHashMap<>(commonAnnotations)
        resolvedAnnotations.putAll(resourceAnnotations)
        labels = Collections.unmodifiableMap(resolvedLabels)
        annotations = Collections.unmodifiableMap(resolvedAnnotations)
    }
}
