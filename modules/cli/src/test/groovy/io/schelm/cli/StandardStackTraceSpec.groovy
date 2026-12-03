// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.cli.invocation.InvocationCli
import spock.lang.Specification

class StandardStackTraceSpec extends Specification {
    def 'enabled outer diagnostics preserve the original JVM trace verbatim including causes suppressed exceptions cycles and common frames'() {
        given:
        def frame = new StackTraceElement('example.AuthoredCode', 'execute', 'AuthoredInput.groovy', 23)
        def cause = new IOException('authored cause detail')
        def failure = new IllegalStateException('authored technical detail Ü', cause)
        def suppressed = new IllegalArgumentException('suppressed technical detail')
        [failure, cause, suppressed].each { it.stackTrace = [frame] as StackTraceElement[] }
        failure.addSuppressed(suppressed)
        cause.initCause(failure)
        def expected = new StringWriter()
        failure.printStackTrace(new PrintWriter(expected))
        def stdout = new ByteArrayOutputStream()
        def stderr = new ByteArrayOutputStream()

        when:
        def code = SchelmCli.run(['-q', '-st', 'resolve', '.'] as String[], new PrintStream(stdout), new PrintStream(stderr), [:],
                { selected -> { request, context -> throw failure } as InvocationCli.Handler })

        then:
        code == 1
        stdout.size() == 0
        def actual = stderr.toString('UTF-8')
        actual.startsWith('schelm: Unexpected operation failure')
        actual.endsWith(expected.toString())
        actual.count('java.lang.IllegalStateException: authored technical detail Ü') == 2 // root plus JVM circular reference
        actual.contains('example.AuthoredCode.execute(AuthoredInput.groovy:23)')
        actual.contains('Suppressed: java.lang.IllegalArgumentException: suppressed technical detail')
        actual.contains('Caused by: java.io.IOException: authored cause detail')
        actual.contains('... 1 more')
        actual.contains('CIRCULAR REFERENCE:')
    }

    def 'ordinary INFO and quiet diagnostics do not automatically dump the original exception'() {
        given:
        def stdout = new ByteArrayOutputStream()
        def stderr = new ByteArrayOutputStream()
        def failure = new IllegalArgumentException('PRIVATE_INPUT_SENTINEL')

        when:
        def code = SchelmCli.run((flags + ['resolve', '.']) as String[], new PrintStream(stdout), new PrintStream(stderr), [:],
                { selected -> { request, context -> throw failure } as InvocationCli.Handler })

        then:
        code == 1
        stdout.size() == 0
        stderr.toString('UTF-8').startsWith('schelm: Unexpected operation failure')
        !stderr.toString('UTF-8').contains('PRIVATE_INPUT_SENTINEL')
        !stderr.toString('UTF-8').contains('\tat ')

        where:
        flags << [[], ['-q']]
    }
}
