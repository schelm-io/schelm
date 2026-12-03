// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

/**
 * Small common boundary for typed Kubernetes targets produced by projections.
 * It represents a rendered resource shape, not a general Kubernetes API model.
 */
interface KubernetesResource {
    /** Returns the ordered document shape consumed by the YAML renderer. */
    Map<String, Object> asDocument()
}
