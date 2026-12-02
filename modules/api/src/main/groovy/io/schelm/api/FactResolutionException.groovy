// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

/** Raised when an Environment cannot supply one unambiguous Fact binding. */
class FactResolutionException extends IllegalStateException {
    /** Application Domain path for which binding was attempted. */
    final String targetPath

    /** Environment Fact name requested by the binding. */
    final String factName

    /** Domain relationship method that should receive the Fact. */
    final String domainField

    FactResolutionException(
        String message,
        String targetPath,
        String factName,
        String domainField,
        Throwable cause = null
    ) {
        super(message, cause)
        this.targetPath = targetPath
        this.factName = factName
        this.domainField = domainField
    }
}
