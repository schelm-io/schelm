// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import java.util.Set;

/** The executable instance and optional declarations for one selected entry in one invocation. */
@FunctionalInterface
public interface EntryExecution {
    void execute(ExecutionContext context) throws Exception;

    default Set<RunKey<?>> provides() { return Set.of(); }
    default Set<RunKey<?>> requires() { return Set.of(); }

    /** Optional authored context for a failed declaration check of a required key. */
    default String requirementContext(RunKey<?> key) { return ""; }
}
