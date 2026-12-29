// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

/** Safe diagnostic fields for selection between two already completed Models. */
final class FactSelectionFailure extends IllegalArgumentException {
    enum Reason { MISSING, AMBIGUOUS, WRONG_TYPE, CONFLICT, UNKNOWN_ROLE, UNADMITTED_CONTRACT }

    final Reason reason
    final String role
    final String domainPath
    final String sourceMember
    final String source
    final String factName
    final String factSource
    final String assignmentSource
    final String assignmentMember
    final String expectedType
    final String actualType
    final List<String> candidates

    FactSelectionFailure(Reason reason, String role, String domainPath, String source,
                         String factName, String factSource, String assignmentSource, String assignmentMember,
                         String expectedType, String actualType, List<String> candidates, String sourceMember = null) {
        super("$reason for role '$role' at '${sourceMember ?: domainPath}' (Application $source, Fact '$factName' at $factSource)")
        this.reason = reason
        this.role = role
        this.domainPath = domainPath
        this.sourceMember = sourceMember
        this.source = source
        this.factName = factName
        this.factSource = factSource
        this.assignmentSource = assignmentSource
        this.assignmentMember = assignmentMember
        this.expectedType = expectedType
        this.actualType = actualType
        this.candidates = List.copyOf(candidates)
    }
}
