// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import io.schelm.renderexec.RunKey

import java.util.function.Predicate
import java.util.function.Supplier

/** Invocation-local named selection over the original Facts of one completed Environment. */
final class FactBindings {
    /** A declared role bound to an original. Assigned handles have no matched publication key. */
    record DeclaredFact(Object value, Class<?> contract, String handle, String origin, String key,
                        String modelSource, String assignmentSource, String assignmentMember,
                        String factOrigin, String replacedOrigin, String replacementDeclaration, List<String> aliases) {}
    private record SelectionSource(Supplier<Object> model, String domainPath, String member) {}
    private record Selection(Fact fact, String handle, FactInventory.Publication publication) {}

    private final Environment environment
    private final FactInventory inventory
    private final String assignmentOrigin
    private final Map<String, String> assignments
    private final Set<String> claimed
    private final Predicate<Class<?>> admittedContract
    private final String scope
    private final String domainPrefix
    private final Map<String, Object> views

    static FactBindings forPackage(Environment environment, String packageId, FactAssignments authored,
                                   String environmentSource = null, Predicate<Class<?>> admittedContract = { Class<?> type -> true },
                                   String assignmentSource = null) {
        if (authored != null && authored.applicationId != packageId)
            throw new IllegalArgumentException('Fact assignments belong to a different Application')
        new FactBindings(environment, environment.factInventory(environmentSource).requireRuntimeInventory(), locateAssignments(authored, assignmentSource),
            Map.copyOf(authored?.roles ?: [:]),
            new LinkedHashSet<String>(), admittedContract, '', '', Map.of())
    }

    /** A selection view of evidence collected from completed models. No assignment claims are made here. */
    static FactBindings forInspection(FactInventory inventory, String packageId, FactAssignments authored,
                                      Predicate<Class<?>> admittedContract, String assignmentSource) {
        if (authored != null && authored.applicationId != packageId)
            throw new IllegalArgumentException('Fact assignments belong to a different Application')
        new FactBindings(null, inventory, locateAssignments(authored, assignmentSource), Map.copyOf(authored?.roles ?: [:]),
            Set.of(), admittedContract, '', '', Map.of())
    }

    String assignedHandle(String mount, String localRole) { assignments[declaredRole(mount, localRole)] }
    String assignmentOrigin() { assignmentOrigin }

    /** Check the host's custody policy against the inventory already collected for this invocation. */
    void requireOriginals(Predicate<Class<?>> admittedOriginal) {
        if (inventory.facts.values().any { !admittedOriginal.test(it.getClass()) })
            throw new IllegalArgumentException('Fact is outside the admitted Operations artifacts')
    }

    private FactBindings(Environment environment, FactInventory inventory, String assignmentOrigin, Map<String, String> assignments, Set<String> claimed,
                         Predicate<Class<?>> admittedContract, String scope, String domainPrefix, Map<String, Object> views) {
        this.environment = environment
        this.inventory = inventory
        this.assignmentOrigin = assignmentOrigin
        this.assignments = assignments
        this.claimed = claimed
        this.admittedContract = admittedContract
        this.scope = scope
        this.domainPrefix = domainPrefix
        this.views = views
    }

    /** Give a Supplier its own role namespace without changing any Model's ownership. */
    FactBindings mount(String roleScope, String providerPath) {
        requireSegment(roleScope)
        new FactBindings(environment, inventory, assignmentOrigin, assignments, claimed, admittedContract, scope + roleScope + '.', domainPrefix + providerPath + '/', views)
    }

    /** Retrieve the exact selected view for this mount, or for a named mount relative to it. */
    public <T> T view(Class<T> type, String mount = null) {
        if (mount != null) requireSegment(mount)
        String selection = mount == null ? scope.dropRight(1) : scope + mount
        Object value = views[selection]
        if (value == null || value.getClass() != type)
            throw new IllegalArgumentException("No selected view of type '${type.name}' at mount '${selection ?: '<root>'}'")
        type.cast(value)
    }

    /** Host entry point after all selected views have been constructed. Shares invocation claims. */
    FactBindings withViews(Map<String, Object> selected) {
        new FactBindings(environment, inventory, assignmentOrigin, assignments, claimed, admittedContract, scope, domainPrefix, Map.copyOf(selected))
    }

    /** Host entry point for a declared requirement. An assignment can bypass reading its key. */
    DeclaredFact bindDeclared(String mount, String localRole, String sourceMember, Supplier<Object> source,
                              Class<?> contract, Supplier<String> key) {
        declared(mount, localRole, sourceMember, source, contract, key, true)
    }

    DeclaredFact inspectDeclared(String mount, String localRole, String sourceMember, Supplier<Object> source,
                                 Class<?> contract, Supplier<String> key) {
        declared(mount, localRole, sourceMember, source, contract, key, false)
    }

    private String declaredRole(String mount, String localRole) {
        requireSegment(localRole)
        if (mount != null) requireSegment(mount)
        scope + (mount == null ? '' : mount + '.') + localRole
    }

    private DeclaredFact declared(String mount, String localRole, String sourceMember, Supplier<Object> source,
                                  Class<?> contract, Supplier<String> key, boolean claim) {
        String role = declaredRole(mount, localRole)
        def selected = select(role, new SelectionSource(source, null, sourceMember ?: '<root>'), contract, key, null, false, claim)
        boolean assigned = assignments.containsKey(role)
        Object model = source.get()
        String origin = inventory.origin(selected.handle())
        List<String> aliases = inventory.publications(selected.handle()).findAll { it.key().type() == contract }
            .collect { it.key().name() }.unique().sort()
        new DeclaredFact(contract.cast(selected.fact()), contract, selected.handle(),
            assigned ? origin : selected.publication().origin(), assigned ? null : selected.publication().key().name(),
            model == null ? null : location(model), assigned ? assignmentOrigin : null,
            assigned ? "/roles/$role".toString() : null, origin, inventory.replacedOrigin(selected.handle()),
            inventory.replacementDeclaration(selected.handle()), List.copyOf(aliases))
    }

    public <T> T require(String localRole, String relativePath, Domain domain, Class<T> contract,
                                     String defaultKey = null, T explicit = null) {
        requireSegment(localRole)
        def source = new SelectionSource({ domain } as Supplier<Object>, domainPrefix + relativePath, null)
        contract.cast(select(scope + localRole, source, contract,
            { defaultKey } as Supplier<String>, explicit, false).fact())
    }

    /** Use unique typed selection only when the caller explicitly opts into that policy. */
    public <T> T requireUnique(String localRole, String relativePath, Domain domain, Class<T> contract) {
        requireSegment(localRole)
        def source = new SelectionSource({ domain } as Supplier<Object>, domainPrefix + relativePath, null)
        contract.cast(select(scope + localRole, source, contract, null, null, true).fact())
    }

    private Selection select(String role, SelectionSource source, Class<?> contract,
                             Supplier<String> key, Object explicit, boolean unique, boolean claim = true) {
        String assigned = assignments[role]
        if (!admittedContract.test(contract))
            throw failure(FactSelectionFailure.Reason.UNADMITTED_CONTRACT, role, source, assigned, environment, contract, [])
        List<FactInventory.Publication> eligible = inventory.advertising(contract)
        List<String> choices = eligible.collect { it.handle() }.unique().sort()
        if (claimed.contains(role))
            throw failure(FactSelectionFailure.Reason.CONFLICT, role, source, assigned, environment, contract, choices)

        FactInventory.Publication selected
        String defaultKey
        if (explicit != null) {
            selected = eligible.find { it.fact().is(explicit) && (assigned == null || assigned == it.handle()) }
            if (selected == null)
                throw failure(FactSelectionFailure.Reason.CONFLICT, role, source, assigned, explicit, contract, choices)
        } else if (assigned != null) {
            Fact target = inventory.facts[assigned]
            if (target == null || !inventory.publications(assigned).any { it.key().type() == contract }) {
                throw failure(target == null ? FactSelectionFailure.Reason.MISSING : FactSelectionFailure.Reason.WRONG_TYPE,
                    role, source, assigned, target ?: environment, contract, choices)
            }
            if (claim) claimed.add(role)
            return new Selection(target, assigned, null)
        } else if (unique) {
            def originals = new IdentityHashMap<Fact, FactInventory.Publication>()
            eligible.each { originals.put(it.fact(), it) }
            if (originals.size() > 1)
                throw failure(FactSelectionFailure.Reason.AMBIGUOUS, role, source, null, environment, contract, choices)
            selected = originals.values().find()
        } else if ((defaultKey = key.get()) != null) {
            if (!RunKey.isQualifiedName(defaultKey) && RunKey.forType(contract).name() != defaultKey)
                throw new IllegalArgumentException("Invalid publication key for role '${role}'")
            selected = inventory.at(new RunKey<>(defaultKey, contract))
            if (selected == null) {
                def sameName = inventory.named(defaultKey)
                if (!sameName.empty) {
                    def candidate = sameName.first()
                    throw failure(FactSelectionFailure.Reason.WRONG_TYPE, role, source, defaultKey,
                        candidate.fact(), contract, sameName.collect { it.key().type().name }.unique().take(4), candidate.origin())
                }
            }
        }
        if (selected == null)
            throw failure(FactSelectionFailure.Reason.MISSING, role, source, defaultKey, environment, contract, choices)
        if (claim) claimed.add(role)
        new Selection(selected.fact(), selected.handle(), selected)
    }

    void verifyAllAssignmentsClaimed() {
        List<String> unknown = (assignments.keySet() - claimed).sort()
        if (unknown) throw failure(FactSelectionFailure.Reason.UNKNOWN_ROLE, unknown.first(), new SelectionSource(null, '', null),
            assignments[unknown.first()], environment, null, unknown)
    }

    boolean hasAssignments() { !assignments.isEmpty() }

    private FactSelectionFailure failure(FactSelectionFailure.Reason reason, String role,
                                                SelectionSource source, String key, Object fact,
                                                Class<?> contract, List<String> choices, String factOrigin = null) {
        Object model = source.model()?.get()
        String factLocation = factOrigin ?: (fact != null && fact.is(inventory.facts[key])
            ? inventory.origin(key) : fact instanceof Fact || fact instanceof Environment ? location(fact) : null)
        new FactSelectionFailure(reason, role, source.domainPath(), model == null ? null : location(model),
            key, FactInventory.diagnosticOrigin(factLocation),
            assignmentOrigin,
            assignments.containsKey(role) ? "/roles/$role".toString() : null,
            contract?.name, fact instanceof Fact ? fact.class.name : null, choices, source.member())
    }

    private static String location(Object model) { KlumObjectSupport.of(model).constructionPath }
    private static String locateAssignments(FactAssignments model, String source) {
        model == null ? null : source ?: location(model)
    }

    private static void requireSegment(String name) {
        if (!(name ==~ /[A-Za-z0-9][A-Za-z0-9_-]*/))
            throw new IllegalArgumentException("Invalid role segment '$name'")
    }
}
