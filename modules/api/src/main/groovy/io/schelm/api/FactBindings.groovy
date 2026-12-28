// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.runtime.KlumObjectSupport

/** Invocation-local named selection over the original Facts of one completed Environment. */
final class FactBindings {
    private final Environment environment
    private final FactInventory inventory
    private final FactAssignments authored
    private final Map<String, String> assignments
    private final Set<String> claimed
    private final String scope
    private final String domainPrefix

    static FactBindings forPackage(Environment environment, String packageId, FactAssignments authored,
                                   String environmentSource = null, Map<String, String> memberSources = [:]) {
        if (authored != null && authored.applicationId != packageId)
            throw new IllegalArgumentException('Fact assignments belong to a different Application')
        new FactBindings(environment, environment.factInventory(environmentSource, memberSources), authored, Map.copyOf(authored?.roles ?: [:]),
            new LinkedHashSet<String>(), '', '')
    }

    private FactBindings(Environment environment, FactInventory inventory, FactAssignments authored, Map<String, String> assignments, Set<String> claimed,
                         String scope, String domainPrefix) {
        this.environment = environment
        this.inventory = inventory
        this.authored = authored
        this.assignments = assignments
        this.claimed = claimed
        this.scope = scope
        this.domainPrefix = domainPrefix
    }

    /** Give a Supplier its own role namespace without changing any Model's ownership. */
    FactBindings mount(String roleScope, String providerPath) {
        requireSegment(roleScope)
        new FactBindings(environment, inventory, authored, assignments, claimed, scope + roleScope + '.', domainPrefix + providerPath + '/')
    }

    public <T extends Fact> T require(String localRole, String relativePath, Domain domain, Class<T> contract,
                                     String defaultKey = null, T explicit = null) {
        select(localRole, relativePath, domain, contract, defaultKey, explicit, false)
    }

    /** Use unique typed selection only when the caller explicitly opts into that policy. */
    public <T extends Fact> T requireUnique(String localRole, String relativePath, Domain domain, Class<T> contract) {
        select(localRole, relativePath, domain, contract, null, null, true)
    }

    private <T extends Fact> T select(String localRole, String relativePath, Domain domain, Class<T> contract,
                                     String defaultKey, T explicit, boolean unique) {
        requireSegment(localRole)
        String role = scope + localRole
        String path = domainPrefix + relativePath
        Map<String, Fact> available = inventory.facts
        List<String> choices = available.findAll { key, fact -> contract.isInstance(fact) }.keySet().sort()
        String key = assignments[role]
        if (claimed.contains(role))
            throw failure(FactSelectionFailure.Reason.CONFLICT, role, path, domain, key, environment, contract, choices)
        if (explicit != null) {
            if (!contract.isInstance(explicit) || !available.values().any { explicit.is(it) } ||
                (key != null && !explicit.is(available[key]))) {
                throw failure(FactSelectionFailure.Reason.CONFLICT, role, path, domain, key, explicit, contract, choices)
            }
            claimed.add(role)
            return explicit
        }
        if (key == null && unique) {
            if (choices.size() > 1)
                throw failure(FactSelectionFailure.Reason.AMBIGUOUS, role, path, domain, null, environment, contract, choices)
            key = choices.find()
        }
        if (key == null) key = defaultKey
        Fact fact = key == null ? null : available[key]
        if (fact == null) throw failure(FactSelectionFailure.Reason.MISSING, role, path, domain, key, environment, contract, choices)
        if (!contract.isInstance(fact))
            throw failure(FactSelectionFailure.Reason.WRONG_TYPE, role, path, domain, key, fact, contract, choices)
        claimed.add(role)
        contract.cast(fact)
    }

    void verifyAllAssignmentsClaimed() {
        List<String> unknown = (assignments.keySet() - claimed).sort()
        if (unknown) throw failure(FactSelectionFailure.Reason.UNKNOWN_ROLE, unknown.first(), '', null,
            assignments[unknown.first()], environment, null, unknown)
    }

    boolean hasAssignments() { !assignments.isEmpty() }

    private FactSelectionFailure failure(FactSelectionFailure.Reason reason, String role,
                                                String path, Domain domain, String key, Object fact,
                                                Class<?> contract, List<String> choices) {
        new FactSelectionFailure(reason, role, path, domain == null ? null : location(domain),
            key, fact.is(inventory.facts[key]) ? inventory.origin(key) : location(fact),
            authored == null ? null : location(authored),
            assignments.containsKey(role) ? "/roles/$role".toString() : null,
            contract?.name, fact instanceof Fact ? fact.class.name : null, choices)
    }

    private static String location(Object model) { KlumObjectSupport.of(model).constructionPath }

    private static void requireSegment(String name) {
        if (!(name ==~ /[A-Za-z0-9][A-Za-z0-9_-]*/))
            throw new IllegalArgumentException("Invalid role segment '$name'")
    }
}
