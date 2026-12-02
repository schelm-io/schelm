// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.cli.invocation.*

/** Synthetic failure through the actual host; absent from the final executable. */
final class DiagnosticFailureLauncher {
    static void main(String[] args) { SchelmCli.launch(args, { selected -> new FailingHandler() }) }

    private static final class FailingHandler implements InvocationCli.Handler<Operation> {
        void execute(Operation request, InvocationCli.Context context) {
            def failure = new IllegalStateException('SECRET_OUTER_SENTINEL', new IllegalArgumentException('SECRET_CAUSE_SENTINEL'))
            failure.addSuppressed(new IOException('SECRET_SUPPRESSED_SENTINEL'))
            failure.stackTrace = [new StackTraceElement('java.lang.String', 'substring', 'SECRET_GENERATED_SOURCE', 42),
                                  new StackTraceElement('SECRET_SCRIPT_CLASS', 'SECRET_METHOD', 'SECRET_FILE', 7)] as StackTraceElement[]
            throw failure
        }
    }
}
