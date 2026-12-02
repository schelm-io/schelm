// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.layer3.Cluster

/**
 * Controls a relative virtual Domain namespace independently of Model containment.
 * Override getAllDomains to rename, hide or deliberately expose linked Domains.
 * Queries retain original instances and never change their ownership or binding.
 */
@DSL
abstract class DomainProvider {
    /** Direct Domain fields only; not an all-Model traversal. */
    @Cluster(includeNulls = false)
    Map<String, Domain> getDomains() { [:] }

    /** Direct Provider fields, mounted under their local member names. */
    @Cluster(includeNulls = false)
    Map<String, DomainProvider> getDomainProviders() { [:] }

    /**
     * Matching direct Domains followed by delegated child results. Each group is
     * ordered by its relative names. Paths are unique across all Domain types;
     * for valid Providers this result is the identity-preserving type filter of
     * getAllDomains(Domain). Custom overrides must maintain that consistency.
     * Duplicate detection covers entries composed for the current query; narrow
     * queries do not make an additional broad query to validate the namespace.
     * Child overrides control their own exposure;
     * the parent validates and prefixes their paths. Aliases retain every path.
     */
    <T extends Domain> Map<String, T> getAllDomains(Class<T> type) {
        DomainQueries.collect(this, type)
    }
}
