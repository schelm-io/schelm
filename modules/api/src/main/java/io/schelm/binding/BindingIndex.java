// SPDX-License-Identifier: Apache-2.0
package io.schelm.binding;

import io.schelm.renderexec.RunKey;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** An invocation-owned address index. Visibility and lifecycle are set by its owner. */
public final class BindingIndex<V> {
    public enum Scope { OPERATIONS, RENDER }

    public record Address(Scope scope, Class<?> contract, String key) {}

    public record Candidate<V>(Address address, V value) {}

    private final Scope scope;
    private final Map<Address, V> addresses = new LinkedHashMap<>();
    private final Map<String, List<Candidate<V>>> names = new LinkedHashMap<>();

    public BindingIndex(Scope scope) {
        this.scope = scope;
    }

    /** Returns the earlier registration on an exact conflict. */
    public V putIfAbsent(RunKey<?> key, V value) {
        var address = address(key);
        V previous = addresses.putIfAbsent(address, value);
        if (previous == null)
            names.computeIfAbsent(key.name(), ignored -> new ArrayList<>()).add(new Candidate<>(address, value));
        return previous;
    }

    public V get(RunKey<?> key) {
        return addresses.get(address(key));
    }

    public List<Candidate<V>> named(String key) {
        return List.copyOf(names.getOrDefault(key, List.of()));
    }

    public List<V> advertising(Class<?> contract) {
        return addresses.entrySet().stream()
                .filter(entry -> entry.getKey().contract() == contract)
                .map(Map.Entry::getValue)
                .toList();
    }

    private Address address(RunKey<?> key) {
        return new Address(scope, key.type(), key.name());
    }
}
