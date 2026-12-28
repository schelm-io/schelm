// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.runtime.KlumObjectSupport

/** An immutable selection index over the original Fact instances. */
final class FactInventory {
    final Map<String, Fact> facts
    private final Map<String, String> origins

    private FactInventory(Map<String, Fact> facts, Map<String, String> origins) {
        this.facts = Collections.unmodifiableMap(facts)
        this.origins = Collections.unmodifiableMap(origins)
    }

    static FactInventory collect(String source, Iterable<FactEntry> entries) {
        Map<String, Fact> facts = new LinkedHashMap<>()
        Map<String, String> origins = new LinkedHashMap<>()
        Map<Fact, String> instances = new IdentityHashMap<>()
        for (FactEntry entry : entries) {
            String origin = source == null
                ? bounded(KlumObjectSupport.of(entry.fact()).constructionPath)
                : bounded(source) + '#/' + bounded(entry.members().collect { it.replace('~', '~0').replace('/', '~1') }.join('/'))
            String earlier = instances.putIfAbsent(entry.fact(), origin)
            if (earlier != null) {
                throw new FactRegistrationFailure(bounded(entry.key()), earlier, origin, true)
            }
            earlier = origins.putIfAbsent(entry.key(), origin)
            if (earlier != null) {
                throw new FactRegistrationFailure(bounded(entry.key()), earlier, origin, false)
            }
            facts.put(entry.key(), entry.fact())
        }
        new FactInventory(facts, origins)
    }

    String origin(String key) { origins.get(key) }

    private static String bounded(String value) {
        (value ?: '<unknown>').take(512).replaceAll(/[\p{Cntrl}]/, '?')
    }
}
