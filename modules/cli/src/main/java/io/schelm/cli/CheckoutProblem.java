// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

/** A host-owned checkout or target selection diagnostic. */
final class CheckoutProblem extends IllegalArgumentException {
    CheckoutProblem(String message) { super(message); }
    CheckoutProblem(String message, Throwable cause) { super(message, cause); }
}
