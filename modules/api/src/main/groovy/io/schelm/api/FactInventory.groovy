// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.runtime.KlumObjectSupport

/** An immutable selection index over the original Fact instances. */
final class FactInventory {
    final Map<String, Fact> facts
    private final Map<String, Registration> registrations
    private final String baseSource
    private final Map<String, String> memberSources

    private FactInventory(Map<String, Registration> registrations, String baseSource, Map<String, String> memberSources) {
        this.registrations = Collections.unmodifiableMap(new LinkedHashMap<>(registrations))
        this.facts = Collections.unmodifiableMap(registrations.collectEntries { key, value -> [(key): value.fact()] })
        this.baseSource = baseSource
        this.memberSources = Map.copyOf(memberSources)
    }

    static FactInventory collect(String source, Iterable<FactEntry> entries) {
        new Collector().shared(source, entries).finish()
    }

    FactInventory withInline(String source, Iterable<FactEntry> entries) {
        def collector = new Collector(this)
        for (FactEntry entry : entries) {
            String origin = entry.members().isEmpty() ? null : memberSources[entry.members().first()]
            collector.shared(origin ?: baseSource ?: source, [entry])
        }
        collector.finish(baseSource, memberSources)
    }

    String origin(String key) { registrations[key]?.origin() }
    String replacedOrigin(String key) { registrations[key]?.replacedOrigin() }

    private record Registration(Fact fact, String origin, String replacedOrigin) {}

    /** One inventory construction, with separate shared and stage tiers. */
    static final class Collector {
        private final Map<String, Registration> shared = new LinkedHashMap<>()
        private final Map<String, Registration> stage = new LinkedHashMap<>()
        private final Map<Fact, String> instances = new IdentityHashMap<>()

        Collector() {}

        private Collector(FactInventory seed) {
            shared.putAll(seed.registrations)
            shared.values().each { instances.put(it.fact(), it.origin()) }
        }

        Collector shared(String source, Iterable<FactEntry> entries) {
            for (FactEntry entry : entries) register(shared, entry, location(source, entry), null)
            this
        }

        void stage(String source, Iterable<FactEntry> entries, Collection<String> replaces) {
            Set<String> pending = new LinkedHashSet<>(replaces)
            if (pending.size() != replaces.size()) throw new FactReplacementFailure('Repeated replacement declaration', null, bounded(source))
            for (FactEntry entry : entries) {
                String origin = location(source, entry)
                Registration original = shared[entry.key()]
                boolean replace = pending.remove(entry.key())
                if (replace) {
                    if (stage.containsKey(entry.key()))
                        throw new FactReplacementFailure('Repeated stage replacement', bounded(entry.key()), origin, stage[entry.key()].origin())
                    if (original == null)
                        throw new FactReplacementFailure('Replacement has no shared Fact', bounded(entry.key()), origin)
                    if (entry.fact().getClass() != original.fact().getClass())
                        throw new FactReplacementFailure('Replacement must have the same Class', bounded(entry.key()), origin, original.origin())
                } else if (original != null) {
                    rejectInstance(entry, origin)
                    throw new FactRegistrationFailure(bounded(entry.key()), original.origin(), origin, false)
                }
                register(stage, entry, origin, replace ? original.origin() : null)
            }
            if (!pending.empty)
                throw new FactReplacementFailure('Unused replacement', bounded(pending.first()), bounded(source))
        }

        FactInventory finish(String baseSource = null, Map<String, String> memberSources = [:]) {
            new FactInventory(shared + stage, baseSource, memberSources)
        }

        private void register(Map<String, Registration> tier, FactEntry entry, String origin, String replaced) {
            rejectInstance(entry, origin)
            Registration earlier = tier.putIfAbsent(entry.key(), new Registration(entry.fact(), origin, replaced))
            if (earlier != null) throw new FactRegistrationFailure(bounded(entry.key()), earlier.origin(), origin, false)
            instances.put(entry.fact(), origin)
        }

        private void rejectInstance(FactEntry entry, String origin) {
            String earlier = instances[entry.fact()]
            if (earlier != null) throw new FactRegistrationFailure(bounded(entry.key()), earlier, origin, true)
        }
    }

    private static String location(String source, FactEntry entry) {
        if (source == null) return bounded(KlumObjectSupport.of(entry.fact()).constructionPath)
        String pointer = entry.members().collect { it.replace('~', '~0').replace('/', '~1') }.join('/')
        bounded(source.replace('%', '%25').replace('#', '%23')) + '#/' + bounded(pointer, '')
    }

    private static String bounded(String value, String fallback = '<unknown>') {
        (value ?: fallback).take(512).replaceAll(/[\p{Cntrl}]/, '?')
    }
}
