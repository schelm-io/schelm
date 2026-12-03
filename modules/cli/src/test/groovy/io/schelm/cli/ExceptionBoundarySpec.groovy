// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.cli.invocation.InvocationCli
import spock.lang.Specification

/** Ordinary summaries omit arbitrary failure text; deliberate technical diagnostics retain it. */
class ExceptionBoundarySpec extends Specification {
    def 'outer host reports #failure.class.simpleName with ordinary or full technical detail only to stderr'() {
        given:
        def stdout = new ByteArrayOutputStream()
        def stderr = new ByteArrayOutputStream()

        when:
        int code = SchelmCli.run(flags + ['resolve', '.'] as String[], new PrintStream(stdout), new PrintStream(stderr), [:],
                { selected -> { request, context -> throw failure } as InvocationCli.Handler })

        then:
        code == 1
        stdout.size() == 0
        stderr.toString('UTF-8').contains('Unexpected operation failure')
        def technical = flags.any { it in ['-v', '-vv', '-st', '--stacktrace'] }
        stderr.toString('UTF-8').contains('INHERITED_MESSAGE_SENTINEL') == technical
        stderr.toString('UTF-8').contains(failure.class.name) == technical
        stderr.toString('UTF-8').contains('at io.schelm.') == technical

        where:
        [flags, failure] << [[[], ['-v'], ['-vv'], ['-q'], ['-st'], ['--stacktrace'], ['-q', '-st']], [new IllegalStateException('INHERITED_MESSAGE_SENTINEL'), new LinkageError('INHERITED_MESSAGE_SENTINEL'), new AssertionError('INHERITED_MESSAGE_SENTINEL')]].combinations()
    }
}
