// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import io.schelm.renderexec.RunKey

/** One original Fact, its inventory handle and its member path relative to the providing group. */
record FactEntry(String handle, Fact fact, List<String> members, RunKey<?> advertisement) {
    FactEntry {
        if (handle == null || handle.isBlank()) throw new IllegalArgumentException('Fact inventory handle must not be blank')
        Objects.requireNonNull(fact, 'Fact')
        members = List.copyOf(members)
    }

    /** The selected model can advertise itself or receive publications from its owning group's getters. */
    static FactEntry model(String handle, Fact fact, List<String> members) {
        new FactEntry(handle, fact, members, null)
    }

    /** Publish the original under a deliberately declared contract using its handle as the key. */
    static <T> FactEntry named(String handle, Fact fact, List<String> members, Class<T> contract) {
        new FactEntry(handle, fact, members, new RunKey<>(handle, contract))
    }
}
