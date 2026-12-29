// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import io.schelm.renderexec.RunKey

import java.util.function.Predicate

/** Invocation-local named selection over the original Facts of one completed Environment. */
final class FactBindings {
    private final Environment environment
    private final FactInventory inventory
    private final FactAssignments authored
    private final Map<String, String> assignments
    private final Set<String> claimed
    private final Predicate<Class<?>> admittedContract
    private final String scope
    private final String domainPrefix

    static FactBindings forPackage(Environment environment, String packageId, FactAssignments authored,
                                   String environmentSource = null, Predicate<Class<?>> admittedContract = { Class<?> type -> true }) {
        if (authored != null && authored.applicationId != packageId)
            throw new IllegalArgumentException('Fact assignments belong to a different Application')
        new FactBindings(environment, environment.factInventory(environmentSource), authored, Map.copyOf(authored?.roles ?: [:]),
            new LinkedHashSet<String>(), admittedContract, '', '')
    }

    private FactBindings(Environment environment, FactInventory inventory, FactAssignments authored, Map<String, String> assignments, Set<String> claimed,
                         Predicate<Class<?>> admittedContract, String scope, String domainPrefix) {
        this.environment = environment
        this.inventory = inventory
        this.authored = authored
        this.assignments = assignments
        this.claimed = claimed
        this.admittedContract = admittedContract
        this.scope = scope
        this.domainPrefix = domainPrefix
    }

    /** Give a Supplier its own role namespace without changing any Model's ownership. */
    FactBindings mount(String roleScope, String providerPath) {
        requireSegment(roleScope)
        new FactBindings(environment, inventory, authored, assignments, claimed, admittedContract, scope + roleScope + '.', domainPrefix + providerPath + '/')
    }

    public <T> T require(String localRole, String relativePath, Domain domain, Class<T> contract,
                                     String defaultKey = null, T explicit = null) {
        select(localRole, relativePath, domain, contract, defaultKey, explicit, false)
    }

    /** Use unique typed selection only when the caller explicitly opts into that policy. */
    public <T> T requireUnique(String localRole, String relativePath, Domain domain, Class<T> contract) {
        select(localRole, relativePath, domain, contract, null, null, true)
    }

    private <T> T select(String localRole, String relativePath, Domain domain, Class<T> contract,
                                     String defaultKey, T explicit, boolean unique) {
        requireSegment(localRole)
        String role = scope + localRole
        String path = domainPrefix + relativePath
        String assigned = assignments[role]
        if (!admittedContract.test(contract))
            throw failure(FactSelectionFailure.Reason.UNADMITTED_CONTRACT, role, path, domain, assigned, environment, contract, [])
        List<FactInventory.Publication> eligible = inventory.advertising(contract)
        List<String> choices = eligible.collect { it.handle() }.unique().sort()
        if (claimed.contains(role))
            throw failure(FactSelectionFailure.Reason.CONFLICT, role, path, domain, assigned, environment, contract, choices)

        FactInventory.Publication selected
        if (explicit != null) {
            selected = eligible.find { it.fact().is(explicit) && (assigned == null || assigned == it.handle()) }
            if (selected == null)
                throw failure(FactSelectionFailure.Reason.CONFLICT, role, path, domain, assigned, explicit, contract, choices)
        } else if (assigned != null) {
            selected = eligible.find { it.handle() == assigned }
            if (selected == null) {
                Fact target = inventory.facts[assigned]
                throw failure(target == null ? FactSelectionFailure.Reason.MISSING : FactSelectionFailure.Reason.WRONG_TYPE,
                    role, path, domain, assigned, target ?: environment, contract, choices)
            }
        } else if (unique) {
            def originals = new IdentityHashMap<Fact, FactInventory.Publication>()
            eligible.each { originals.put(it.fact(), it) }
            if (originals.size() > 1)
                throw failure(FactSelectionFailure.Reason.AMBIGUOUS, role, path, domain, null, environment, contract, choices)
            selected = originals.values().find()
        } else if (defaultKey != null) {
            if (!RunKey.isQualifiedName(defaultKey) && RunKey.forType(contract).name() != defaultKey)
                throw new IllegalArgumentException("Invalid publication key for role '${role}'")
            selected = inventory.at(new RunKey<>(defaultKey, contract))
            if (selected == null) {
                def sameName = inventory.named(defaultKey)
                if (!sameName.empty) {
                    def candidate = sameName.first()
                    throw failure(FactSelectionFailure.Reason.WRONG_TYPE, role, path, domain, defaultKey,
                        candidate.fact(), contract, sameName.collect { it.key().type().name }.unique().take(4), candidate.origin())
                }
            }
        }
        if (selected == null)
            throw failure(FactSelectionFailure.Reason.MISSING, role, path, domain, defaultKey, environment, contract, choices)
        claimed.add(role)
        contract.cast(selected.fact())
    }

    void verifyAllAssignmentsClaimed() {
        List<String> unknown = (assignments.keySet() - claimed).sort()
        if (unknown) throw failure(FactSelectionFailure.Reason.UNKNOWN_ROLE, unknown.first(), '', null,
            assignments[unknown.first()], environment, null, unknown)
    }

    boolean hasAssignments() { !assignments.isEmpty() }

    private FactSelectionFailure failure(FactSelectionFailure.Reason reason, String role,
                                                String path, Domain domain, String key, Object fact,
                                                Class<?> contract, List<String> choices, String factOrigin = null) {
        new FactSelectionFailure(reason, role, path, domain == null ? null : location(domain),
            key, factOrigin ?: (fact.is(inventory.facts[key]) ? inventory.origin(key) : fact instanceof Fact || fact instanceof Environment ? location(fact) : null),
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
