// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import groovy.transform.PackageScope
import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import io.schelm.binding.AuthoredModelProperty
import io.schelm.binding.BindingIndex
import io.schelm.binding.ProvisionDeclarations
import io.schelm.renderexec.PreparedProvisionFailure
import io.schelm.renderexec.RunKey

/** One effective tier of inventory occurrences and their exact advertised addresses. */
final class FactInventory {
    final Map<String, Fact> facts
    private final Map<String, Registration> registrations
    private final BindingIndex<Publication> publications
    private final String baseSource
    private final Map<String, String> memberSources
    final List<PendingPublication> pending
    final List<PublicationConflict> conflicts
    final boolean visibilityPending
    private final boolean inspection

    private FactInventory(Map<String, Registration> registrations, String baseSource, Map<String, String> memberSources,
                          boolean inspection, boolean visibilityPending, List<PublicationConflict> sharedConflicts,
                          List<PendingPublication> replacedPending) {
        this.registrations = Collections.unmodifiableMap(new LinkedHashMap<>(registrations))
        this.facts = Collections.unmodifiableMap(registrations.collectEntries { key, value -> [(key): value.fact] })
        this.publications = new BindingIndex<>(BindingIndex.Scope.OPERATIONS)
        List<PublicationConflict> found = []
        registrations.values().each { registration ->
            registration.publications.each { add(publications, it, inspection ? found : null) }
        }
        this.pending = List.copyOf(registrations.values().collectMany { it.pending } + replacedPending)
        this.conflicts = List.copyOf((found + sharedConflicts).unique { [it.key(), it.firstOrigin(), it.secondOrigin()] })
        this.visibilityPending = visibilityPending
        this.inspection = inspection
        this.baseSource = baseSource
        this.memberSources = Map.copyOf(memberSources)
    }

    static FactInventory collect(String source, Iterable<FactEntry> entries) {
        new Collector().shared(source, entries).finish()
    }

    FactInventory withInline(String source, Object owner, List<FactEntry> direct, Map<String, FactProvider> groups) {
        def collector = new Collector(this)
        def inline = new LinkedHashMap<String, Registration>()
        def locate = { FactEntry entry ->
            String override = entry.members().isEmpty() ? null : memberSources[entry.members().first()]
            location(override ?: baseSource ?: source, entry)
        }
        collector.contribute(collector.shared, inline, direct, locate)
        groups.each { member, group ->
            List<FactEntry> entries = groupEntries(member, group)
            def local = new LinkedHashMap<String, Registration>()
            collector.contribute(collector.shared, local, entries, locate)
            collector.attach(group, local.values(), ownerLocation(memberSources[member] ?: baseSource ?: source, [member]))
            inline.putAll(local)
        }
        collector.attach(owner, inline.values(), ownerLocation(baseSource ?: source, []))
        collector.finish(baseSource, memberSources)
    }

    /** Provides handle references during Model completion without reading publication getters. */
    static Map<String, Fact> handles(FactInventory external, List<FactEntry> entries) {
        def collector = external == null ? new Collector() : new Collector(external)
        for (FactEntry entry : entries) {
            String override = entry.members().isEmpty() ? null : external?.memberSources?.get(entry.members().first())
            collector.registerOccurrence(collector.shared, entry, location(override ?: external?.baseSource, entry), null)
        }
        Collections.unmodifiableMap(collector.shared.collectEntries { key, value -> [(key): value.fact] })
    }

    static List<FactEntry> groupEntries(String member, FactProvider group) {
        group.factEntries().collect { entry ->
            new FactEntry(entry.handle(), entry.fact(), [member] + entry.members(), entry.advertisement())
        }
    }

    String origin(String handle) { registrations[handle]?.origin }
    String replacedOrigin(String handle) { registrations[handle]?.replacedOrigin }
    String replacementDeclaration(String handle) { registrations[handle]?.replacementDeclaration }
    List<Publication> publications(String handle) { List.copyOf(registrations[handle]?.publications ?: []) }
    Set<Class<?>> contracts(String handle) { Set.copyOf(registrations[handle]?.contracts ?: []) }

    FactInventory requireRuntimeInventory() {
        if (inspection) throw new IllegalArgumentException('Cannot prepare views with an inspection inventory')
        this
    }

    FactInventory requireInspectionInventory() {
        if (!inspection) throw new IllegalArgumentException('Environment requires an inspection inventory')
        this
    }

    Publication at(RunKey<?> key) { publications.get(key) }
    List<Publication> named(String key) { publications.named(key).collect { it.value() } }
    List<Publication> advertising(Class<?> contract) { publications.advertising(contract) }

    record Publication(String handle, RunKey<?> key, Fact fact, String origin) {}
    enum Visibility { EFFECTIVE, SHARED_ONLY }
    record PendingPublication(String handle, Class<?> contract, String key, String origin, Visibility visibility) {
        boolean effective() { visibility == Visibility.EFFECTIVE }
        boolean couldPublish(String name) { effective() && (key == null || key == name) }
    }
    record PublicationConflict(RunKey<?> key, String firstOrigin, String secondOrigin, Visibility visibility) {
        boolean effective() { visibility == Visibility.EFFECTIVE }
    }

    private static final class Registration {
        final String handle
        final Fact fact
        final String origin
        final String replacedOrigin
        String replacementDeclaration
        final List<Publication> publications = []
        final List<PendingPublication> pending = []
        final Set<Class<?>> contracts = new LinkedHashSet<>()

        Registration(String handle, Fact fact, String origin, String replacedOrigin) {
            this.handle = handle
            this.fact = fact
            this.origin = origin
            this.replacedOrigin = replacedOrigin
        }

        void advertise(RunKey<?> key, String location) {
            publications.add(new Publication(handle, key, fact, location))
            contracts.add(key.type())
        }
    }

    /** Collects completed selected roots before constructing the Environment LINK. */
    static final class Collector {
        private final Map<String, Registration> shared = new LinkedHashMap<>()
        private final Map<String, Registration> stage = new LinkedHashMap<>()
        private final Map<Fact, String> instances = new IdentityHashMap<>()
        private final BindingIndex<Publication> sharedPublications = new BindingIndex<>(BindingIndex.Scope.OPERATIONS)
        private final ProvisionDeclarations.Reads reads = new ProvisionDeclarations.Reads()
        private final boolean inspection
        private final boolean visibilityPending
        private final List<PublicationConflict> sharedConflicts = []
        private final List<PendingPublication> replacedPending = []

        Collector() { this(false, false) }

        /** Use completed contributions and read only ordinary authored publication properties. */
        static Collector forInspection(boolean visibilityPending) { new Collector(true, visibilityPending) }

        private Collector(boolean inspection, boolean visibilityPending) {
            this.inspection = inspection
            this.visibilityPending = visibilityPending
        }

        private Collector(FactInventory seed) {
            this(seed.inspection, seed.visibilityPending)
            shared.putAll(seed.registrations)
            shared.values().each { instances.put(it.fact, it.origin) }
            sharedConflicts.addAll(seed.conflicts.findAll { !it.effective() })
            replacedPending.addAll(seed.pending.findAll { !it.effective() })
        }

        Collector shared(String source, Iterable<FactEntry> entries, FactProvider owner = null) {
            def local = new LinkedHashMap<String, Registration>()
            contribute(shared, local, entries, { location(source, it) })
            if (owner != null) attach(owner, local.values(), ownerLocation(source, []))
            local.values().each { registration ->
                registration.publications.each { add(sharedPublications, it, inspection ? sharedConflicts : null, Visibility.SHARED_ONLY) }
            }
            this
        }

        void stage(String source, Iterable<FactEntry> entries, Collection<String> replaces, FactProvider owner = null,
                   String declarationFile = null, List<String> declarationMembers = []) {
            Set<String> pending = new LinkedHashSet<>(replaces)
            if (pending.size() != replaces.size()) throw new FactReplacementFailure('Repeated replacement declaration', null, bounded(source))
            List<Registration> local = []
            for (FactEntry entry : entries) {
                String origin = location(source, entry)
                Registration original = shared[entry.handle()]
                boolean replace = pending.remove(entry.handle())
                if (replace) {
                    if (stage.containsKey(entry.handle()))
                        throw new FactReplacementFailure('Repeated stage replacement', bounded(entry.handle()),
                            diagnosticOrigin(origin), diagnosticOrigin(stage[entry.handle()].origin))
                    if (original == null)
                        throw new FactReplacementFailure('Replacement has no shared Fact', bounded(entry.handle()), diagnosticOrigin(origin))
                    if (entry.fact().getClass() != original.fact.getClass())
                        throw new FactReplacementFailure('Replacement must have the same Class', bounded(entry.handle()),
                            diagnosticOrigin(origin), diagnosticOrigin(original.origin))
                    original.pending.each {
                        replacedPending.add(new PendingPublication(it.handle(), it.contract(), it.key(), it.origin(), Visibility.SHARED_ONLY))
                    }
                } else if (original != null) {
                    rejectInstance(entry, origin)
                    throw new FactRegistrationFailure(bounded(entry.handle()), diagnosticOrigin(original.origin), diagnosticOrigin(origin), false)
                }
                Registration registered = register(stage, entry, origin, replace ? original.origin : null)
                if (replace && declarationFile != null)
                    registered.replacementDeclaration = ownerLocation(declarationFile, declarationMembers + [replaces.toList().indexOf(entry.handle()).toString()])
                local.add(registered)
            }
            if (!pending.empty)
                throw new FactReplacementFailure('Unused replacement', bounded(pending.first()), bounded(source))
            if (owner != null) attach(owner, local, ownerLocation(source, []))
        }

        FactInventory finish(String baseSource = null, Map<String, String> memberSources = [:]) {
            new FactInventory(shared + stage, baseSource, memberSources, inspection, visibilityPending, sharedConflicts, replacedPending)
        }

        private void contribute(Map<String, Registration> tier, Map<String, Registration> local,
                                Iterable<FactEntry> entries, Closure<String> locate) {
            for (FactEntry entry : entries)
                local[entry.handle()] = register(tier, entry, locate(entry), null)
        }

        private Registration register(Map<String, Registration> tier, FactEntry entry, String origin, String replaced) {
            def registration = registerOccurrence(tier, entry, origin, replaced)
            def declarations = atOrigin(origin) { ProvisionDeclarations.self(entry.fact().getClass()) }
            if (entry.advertisement() != null) {
                if (!declarations.empty)
                    throw new FactPublicationFailure("Fact has both a typed registration and self-publications", diagnosticOrigin(origin))
                def key = entry.advertisement()
                if (!RunKey.isQualifiedName(key.name()) || key.type() == null || !key.type().isInstance(entry.fact()))
                    throw new FactPublicationFailure("Invalid typed Fact advertisement", diagnosticOrigin(origin))
                registration.advertise(key, origin)
            }
            declarations.each { declaration ->
                registration.contracts.add(declaration.contract())
                if (inspection && declaration.selector() != null &&
                        !AuthoredModelProperty.matches(entry.fact().getClass(), declaration.selector())) {
                    registration.pending.add(new PendingPublication(entry.handle(), declaration.contract(), null, origin, Visibility.EFFECTIVE))
                    return
                }
                atOrigin(origin) {
                    declaration.keys(entry.fact(), reads).each { registration.advertise(it, origin) }
                }
            }
            registration
        }

        private Registration registerOccurrence(Map<String, Registration> tier, FactEntry entry, String origin, String replaced) {
            rejectInstance(entry, origin)
            Registration earlier = tier[entry.handle()]
            if (earlier != null)
                throw new FactRegistrationFailure(bounded(entry.handle()), diagnosticOrigin(earlier.origin), diagnosticOrigin(origin), false)
            def registration = new Registration(entry.handle(), entry.fact(), origin, replaced)
            tier[entry.handle()] = registration
            instances.put(entry.fact(), origin)
            registration
        }

        private void attach(Object owner, Collection<Registration> originals, String origin) {
            def local = new IdentityHashMap<Fact, Registration>()
            originals.each { local.put(it.fact, it) }
            atOrigin(origin) {
                ProvisionDeclarations.getters(owner.getClass()).each { declaration ->
                    if (inspection && !AuthoredModelProperty.matches(owner.getClass(), declaration.getter())) {
                        String name = declaration.selector() == null ? declaration.staticKey().name() : null
                        def candidates = originals.findAll { declaration.contract().isInstance(it.fact) }
                        if (candidates.empty)
                            throw new FactPublicationFailure("@Provides ${bounded(declaration.relationship())} has no compatible nominated Fact",
                                diagnosticOrigin(origin))
                        candidates.each {
                            it.pending.add(new PendingPublication(it.handle, declaration.contract(), name, origin, Visibility.EFFECTIVE))
                        }
                        return
                    }
                    boolean readKey = !inspection || declaration.selector() == null ||
                        AuthoredModelProperty.matches(owner.getClass(), declaration.selector())
                    def keys = readKey ? declaration.keys(owner, reads) : []
                    String member = declaration.relationship()
                    Object provided
                    try {
                        provided = declaration.read(owner, reads)
                    } catch (PreparedProvisionFailure failure) {
                        throw failure
                    } catch (RuntimeException | AssertionError ignored) {
                        throw new FactPublicationFailure("Cannot read @Provides ${bounded(member)}", diagnosticOrigin(origin))
                    }
                    def registration = local.get(provided)
                    if (registration == null)
                        throw new FactPublicationFailure("@Provides ${bounded(member)} must return a nominated original Fact", diagnosticOrigin(origin))
                    registration.contracts.add(declaration.contract())
                    if (!readKey)
                        registration.pending.add(new PendingPublication(registration.handle, declaration.contract(), null, origin, Visibility.EFFECTIVE))
                    keys.each { registration.advertise(it, "${origin} (${member})".toString()) }
                }
            }
        }

        private void rejectInstance(FactEntry entry, String origin) {
            String earlier = instances[entry.fact()]
            if (earlier != null)
                throw new FactRegistrationFailure(bounded(entry.handle()), diagnosticOrigin(earlier), diagnosticOrigin(origin), true)
        }

        private static <T> T atOrigin(String origin, Closure<T> action) {
            try {
                action()
            } catch (PreparedProvisionFailure failure) {
                throw new FactPublicationFailure(failure.message, diagnosticOrigin(origin), null, failure)
            }
        }
    }

    private static void add(BindingIndex<Publication> index, Publication publication,
                            List<PublicationConflict> conflicts, Visibility visibility = Visibility.EFFECTIVE) {
        def previous = index.putIfAbsent(publication.key(), publication)
        if (previous != null) {
            def key = publication.key()
            if (conflicts != null) {
                conflicts.add(new PublicationConflict(key, previous.origin(), publication.origin(), visibility))
                return
            }
            throw new FactPublicationFailure("Duplicate Fact publication '${bounded(key.name())}' for ${bounded(key.type().name)}",
                diagnosticOrigin(previous.origin()), diagnosticOrigin(publication.origin()))
        }
    }

    private static String location(String source, FactEntry entry) {
        source == null ? (KlumObjectSupport.of(entry.fact()).constructionPath ?: '<unknown>') : ownerLocation(source, entry.members())
    }

    private static String ownerLocation(String source, List<String> members) {
        if (source == null) return '<unknown>'
        // Keep authored location evidence whole. Only diagnostics apply display limits.
        String pointer = members.collect { it.replace('~', '~0').replace('/', '~1') }.join('/')
        source.replace('%', '%25').replace('#', '%23') + '#/' + pointer
    }

    @PackageScope
    static String diagnosticOrigin(String origin) {
        if (origin == null) return null
        int marker = origin.indexOf('#/')
        if (marker < 0) return boundedOriginPart(origin)
        boundedOriginPart(origin.substring(0, marker)) + '#/' + boundedOriginPart(origin.substring(marker + 2))
    }

    private static String boundedOriginPart(String part) {
        part.take(512).replaceAll(/[\p{Cc}\p{Cf}\p{Zl}\p{Zp}]/, '?')
    }

    private static String bounded(String value) {
        (value ?: '<unknown>').take(512).replaceAll(/[\p{Cntrl}]/, '?')
    }
}
