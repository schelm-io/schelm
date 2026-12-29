// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

/** Controlled publication diagnostics for a selected inventory source. */
final class FactPublicationFailure extends IllegalArgumentException {
    final String problem
    final String origin
    final String conflictingOrigin

    FactPublicationFailure(String problem, String origin, String conflictingOrigin = null, Throwable cause = null) {
        super("${problem} at ${origin}" + (conflictingOrigin == null ? '' : " and ${conflictingOrigin}"), cause)
        this.problem = problem
        this.origin = origin
        this.conflictingOrigin = conflictingOrigin
    }
}
