// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

/** An original Fact and its member path relative to the providing group. */
record FactEntry(String key, Fact fact, List<String> members) {
    FactEntry {
        if (key == null || key.isBlank()) throw new IllegalArgumentException('Fact key must not be blank')
        Objects.requireNonNull(fact, 'Fact')
        members = List.copyOf(members)
    }
}
