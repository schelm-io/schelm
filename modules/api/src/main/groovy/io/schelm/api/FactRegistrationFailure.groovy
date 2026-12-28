// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

/** Bounded provenance for two registrations in one completed Environment. */
final class FactRegistrationFailure extends IllegalArgumentException {
    final String key
    final String firstOrigin
    final String secondOrigin
    final boolean repeatedInstance

    FactRegistrationFailure(String key, String firstOrigin, String secondOrigin, boolean repeatedInstance) {
        super((repeatedInstance ? 'Fact instance registered twice' : "Duplicate Fact key '$key'") +
            " at $firstOrigin and $secondOrigin")
        this.key = key
        this.firstOrigin = firstOrigin
        this.secondOrigin = secondOrigin
        this.repeatedInstance = repeatedInstance
    }
}
