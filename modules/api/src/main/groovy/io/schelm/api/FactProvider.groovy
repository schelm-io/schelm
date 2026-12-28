// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

/** Explicit registrations from a completed typed group. */
interface FactProvider {
    Iterable<FactEntry> factEntries()
}
