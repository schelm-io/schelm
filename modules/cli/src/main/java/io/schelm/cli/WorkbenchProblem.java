// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

/** A fixed explanation from an Operations authoring boundary. */
final class WorkbenchProblem extends IllegalArgumentException {
    WorkbenchProblem(String message) { super(message); }
}
