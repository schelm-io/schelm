// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import groovy.transform.CompileStatic

import java.util.*

/** Bounded default delegation deliberately does not traverse the Model graph. */
@CompileStatic
final class DomainQueries {
    private DomainQueries() {}

    // Active delegation only: revisiting a Provider at a different mount is legal.
    private static final ThreadLocal<Set<DomainProvider>> ACTIVE = new ThreadLocal<>()

    static <T extends Domain> Map<String, T> collect(DomainProvider provider, Class<T> type) {
        Objects.requireNonNull(type, "Domain query type")
        Set<DomainProvider> active = ACTIVE.get()
        boolean root = active == null
        if (root) {
            active = Collections.newSetFromMap(new IdentityHashMap<>())
            ACTIVE.set(active)
        }
        if (!active.add(provider))
            throw new IllegalArgumentException("Cyclic DomainProvider delegation at " + provider.getClass().getName())
        try {
            Map<String, T> result = new LinkedHashMap<>()
            Map<String, Domain> direct = provider.getDomains()
            direct.keySet().each { String name -> path(name) }
            new TreeMap<String, Domain>(direct).each { String name, Domain domain ->
                if (type.isInstance(domain)) add(result, name, type.cast(domain))
            }
            Map<String, DomainProvider> children = provider.getDomainProviders()
            children.keySet().each { String name -> path(name) }
            new TreeMap<String, DomainProvider>(children).each { String mount, DomainProvider child ->
                if (mount.contains("/")) throw new IllegalArgumentException("Provider mount must be one member name: " + mount)
                Map<String, T> exposed = Objects.requireNonNull(child.getAllDomains(type), "Child Domain query result")
                exposed.keySet().each { String relative -> path(relative) }
                new TreeMap<String, T>(exposed).each { String relative, T domain ->
                    if (!type.isInstance(domain))
                        throw new IllegalArgumentException("Domain at '" + mount + "/" + relative + "' does not match " + type.getName())
                    add(result, mount + "/" + relative, domain)
                }
            }
            return Collections.unmodifiableMap(result)
        } finally {
            active.remove(provider)
            if (root) ACTIVE.remove()
        }
    }

    private static void path(String path) {
        if (path == null || path.isEmpty() || path.contains("\\"))
            throw new IllegalArgumentException("Invalid relative Domain path: " + path)
        for (String segment : path.split("/", -1)) {
            if (segment.isBlank() || segment.equals(".") || segment.equals(".."))
                throw new IllegalArgumentException("Invalid relative Domain path: " + path)
        }
    }

    private static <T> void add(Map<String, T> result, String path, T domain) {
        if (result.containsKey(path)) throw new IllegalArgumentException("Duplicate Domain path '" + path + "'")
        result.put(path, domain)
    }
}
