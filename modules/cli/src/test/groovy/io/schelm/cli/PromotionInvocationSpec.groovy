// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.cli.invocation.*
import spock.lang.Specification
import spock.lang.Unroll

class PromotionInvocationSpec extends Specification {
    def 'promotion input is a completed declarative Model with source and independent target version'() {
        given:
        def models = []
        def requests = []
        def contexts = []
        def parser = new InvocationCli({ selected ->
            { request, context -> requests << request; contexts << context } as InvocationCli.Handler
        }, { models << it })
        def out = new StringWriter(), err = new StringWriter()

        when:
        int code = parser.run(['-v', 'promote', 'candidate.zip', '--to-version', '1.2.0', '--output', 'release.zip', '-v'] as String[],
                [:], new PrintWriter(out), new PrintWriter(err))

        then:
        code == 0
        models.size() == 1
        requests.size() == 1
        requests.first() instanceof PromoteInvocation
        requests.first().source == 'candidate.zip'
        requests.first().targetVersion == '1.2.0'
        requests.first().output == 'release.zip'
        contexts.first().level == DiagnosticLevel.TRACE
        contexts.first().stacktrace
        !InvocationCli.fields(PromoteInvocation)*.name.contains('checkout')
    }

    @Unroll
    def 'promotion help and tool version bypass incomplete input and invalid environment: #args'() {
        given:
        def out = new ByteArrayOutputStream()
        def err = new ByteArrayOutputStream()
        int handlers = 0, models = 0

        when:
        int code = SchelmCli.run(args as String[], new PrintStream(out), new PrintStream(err),
                [SCHELM_VERBOSITY: 'invalid'], { handlers++; throw new AssertionError('handler bypass required') }, { level -> }, { models++ })

        then:
        code == 0
        handlers == 0 && models == 0
        out.size() > 0
        err.size() == 0

        where:
        args << [['promote', '--help'], ['promote', '--version'], ['promote', '-V'], ['--help'], ['--version']]
    }

    @Unroll
    def 'invalid promotion syntax never constructs a Model or dispatches: #args'() {
        given:
        def out = new ByteArrayOutputStream()
        def err = new ByteArrayOutputStream()
        int handlers = 0, models = 0

        when:
        int code = SchelmCli.run(args as String[], new PrintStream(out), new PrintStream(err), [:],
                { handlers++; throw new AssertionError('invalid input must not dispatch') }, { level -> }, { models++ })

        then:
        code != 0
        handlers == 0 && models == 0
        out.size() == 0
        err.size() > 0

        where:
        args << [['promote'], ['promote', 'candidate.zip'], ['promote', 'candidate.zip', '--to-version', '1.2.0'],
                 ['promote', 'candidate.zip', '--output', 'release.zip'],
                 ['promote', 'candidate.zip', '--to-version', '1.2.0', '-o', 'release.zip', '-q', '-v'],
                 ['promote', 'candidate.zip', '--to-version', '1.2.0', '-o', 'release.zip', '-v=secret']]
    }
}
