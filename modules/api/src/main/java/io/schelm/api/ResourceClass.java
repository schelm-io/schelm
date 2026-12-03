// SPDX-License-Identifier: Apache-2.0
package io.schelm.api;

/**
 * Semantic workload sizing vocabulary supplied to application schemas.
 * Concrete CPU, memory, placement, and runtime policy belong to the selected
 * Environment and may differ for the same value.
 */
public enum ResourceClass {
    /** Small workload within the selected Environment. */
    LOW,

    /** Ordinary workload and the Order reference application's default. */
    MEDIUM,

    /** Large workload within the selected Environment. */
    LARGE
}
