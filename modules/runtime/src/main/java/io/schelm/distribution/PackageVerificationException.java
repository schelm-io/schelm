// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

/** Controlled source/pin advice, safe to show without projecting arbitrary retrieval exception messages. */
public final class PackageVerificationException extends IllegalArgumentException {
    PackageVerificationException(String advice) { super(advice); }
    PackageVerificationException(String advice, Throwable cause) { super(advice, cause); }
}
