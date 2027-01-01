// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation

import com.blackbuild.klum.ast.runtime.KlumModelException
import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import com.blackbuild.klum.ast.runtime.validation.KlumValidationException
import com.blackbuild.klum.cli.KlumCli.InputFailure
import groovy.json.JsonOutput
import io.schelm.cli.ExitStatus
import io.schelm.cli.GitOpsDescriptor
import spock.lang.Specification
import spock.lang.Unroll
import picocli.CommandLine

class InvocationCliSpec extends Specification {
    List<Operation> handled = []
    List<InvocationCli.Context> contexts = []
    List<Invocation> constructed = []
    List<Class> dependencies = []
    StringWriter output = new StringWriter()
    StringWriter diagnostic = new StringWriter()
    def out = new PrintWriter(output, true)
    def err = new PrintWriter(diagnostic, true)
    InvocationCli probe = new InvocationCli({ selected ->
        dependencies << selected.class
        return { context ->
            handled << selected
            contexts << context
        } as InvocationCli.Handler
    }, { constructed << it })

    int run(List<String> args, Map<String, String> env = [:]) { probe.run(args as String[], env, out, err) }

    private def construct(CommandLine.ParseResult parsing, Map<String, String> env) {
        InvocationCli.CORE.construct(parsing, [:], { bound -> probe.applyDiagnostics(bound, env) })
    }

    def 'concrete command declarations own the grammar and selected child has parent scope'() {
        when:
        def cli = InvocationCli.grammar(out, err)
        def completed = construct(cli.parseArgs('-v', 'render', 'checkout with spaces',
                '-s', 'test', '-o', 'output with spaces'), [:])

        then:
        handled.empty
        cli.subcommands.keySet() == ['resolve', 'render', 'schemas', 'promote', 'ops'] as Set
        completed.command() == 'render'
        def child = completed.model.render
        completed.selected.is(child)
        child instanceof RenderInvocation
        child.target == 'checkout with spaces'
        child.output == 'output with spaces'
        child.stage == 'test'
        child.invocation.is(completed.model)
        completed.sources == ['/render/target': 'argv', '/render/stage': 'argv',
                              '/render/output': 'argv', '/tool/level': 'argv']

        when:
        probe.dispatch(completed, out, err)

        then:
        handled.first().is(child)
        contexts*.level == [DiagnosticLevel.DEBUG]
    }

    @Unroll
    def 'help and version bypass construction and services: #args'() {
        expect:
        run(args, [SCHELM_VERBOSITY: 'invalid']) == 0
        constructed.empty
        dependencies.empty
        handled.empty
        output.toString().contains(expected)
        diagnostic.toString().empty

        where:
        args                                      | expected
        ['--help']                                | 'resolve'
        ['--version']                             | 'schelm '
        ['render', '--help']                       | '--stage'
        ['resolve', '--help']                      | '[<target>]'
        ['ops', '--help']                          | 'Inspect declared bindings'
        ['ops', '--version']                        | 'schelm '
        ['ops', 'inspect', '--help']               | '--format'
        ['ops', 'inspect', '--version']            | 'schelm '
        ['schemas', '--help']                      | 'Run resolve --release first'
        ['schemas', '--version']                   | 'schelm '
        ['render', '--version']                    | 'schelm '
        ['-h']                                    | 'resolve'
        ['resolve', '-V']                          | 'schelm '
        ['-q', 'render', '-vv', '--help']           | '--stage'
        ['-st', 'render', '--help']                  | '--stacktrace'
        ['resolve', '-st', '--version']             | 'schelm '
    }

    def 'schemas selects only checkout and completed common diagnostics'() {
        expect:
        run(['-q', 'schemas', 'checkout with spaces']) == 0
        handled.first() instanceof SchemasInvocation
        handled.first().target == 'checkout with spaces'
        contexts*.level == [DiagnosticLevel.ERROR]
        output.toString().empty
        diagnostic.toString().empty
    }

    def 'ops validates the action options before constructing a handler'() {
        expect:
        run(['ops', 'validate', '--checkout', 'checkout', '--deployment', 'orders', '-s', 'test']) == 0
        with(handled.first() as OpsInvocation) {
            action == OpsAction.VALIDATE
            checkout == 'checkout'
            deployment == 'orders'
            stage == 'test'
        }
        run(['ops', 'inspect', 'checkout/schelm.yaml', '-s', 'test', '--format', 'json']) == 0
        with(handled.last() as OpsInvocation) {
            action == OpsAction.INSPECT
            target == 'checkout/schelm.yaml'
            stage == 'test'
            format == OpsFormat.JSON
        }

        when:
        def before = dependencies.size()

        then:
        run(['ops', 'validate', 'checkout', '--operations', 'central']) == 3
        run(['ops', 'template', '--deployment', 'orders', '--operations', 'central']) == 3
        run(['ops', 'ide', 'checkout']) == 3
        run(['ops', 'validate', 'checkout', '--format', 'text']) == 3
        run(['ops', 'inspect', 'checkout', '--format']) == 2
        run(['ops', 'inspect', 'checkout', '--format', 'yaml']) != 0
        run(['ops', 'schemas', 'checkout', '--unknown']) == 2
        run(['ops', 'unknown', 'checkout']) != 0
        dependencies.size() == before
    }

    def 'the workbench help lists inspection and init is rejected without dispatch'() {
        when:
        int help = run(['ops', '--help'])

        then:
        help == 0
        output.toString().contains('Select inspect, validate, template, schemas or ide.')
        !output.toString().contains('validate, init')
        handled.empty

        when:
        int removed = run(['ops', 'init', '--checkout', 'gitops'])

        then:
        removed != 0
        handled.empty
    }

    def 'an assessment status passes through dispatch with its report'() {
        given:
        def invocation = new InvocationCli({ selected ->
            { context ->
                context.out().println('assessment report')
                status
            } as InvocationCli.StatusHandler
        })

        expect:
        invocation.run(['ops', 'inspect'] as String[], [:], out, err) == status.code()
        output.toString().readLines() == ['assessment report']
        diagnostic.toString().empty

        where:
        status << [ExitStatus.SUCCESS, ExitStatus.INCOMPLETE, ExitStatus.PARTIAL]
    }

    def 'compiled documentation and semantic defaults and enum tokens feed help consistently'() {
        when:
        run(['render', '--help'])

        then:
        output.toString().contains('Semantic default: info')
        output.toString().contains('error, info, debug, trace')
        output.toString().contains('Explicit GitOps root')
        output.toString().contains('-s, --stage')
        output.toString().contains('-o, --output')
        output.toString().contains('-v, --verbose')
        output.toString().contains('-q, --quiet')
        output.toString().contains('-st, --stacktrace')
        !output.toString().contains('--verbosity')

        when:
        run(['resolve', 'work'])

        then:
        contexts*.level == [DiagnosticLevel.INFO]
        constructed.last().tool.level == DiagnosticLevel.INFO
    }

    def 'stacktrace is a semantic independent option: #args -> #expected'() {
        expect:
        run(args) == 0
        constructed.last().tool.stacktrace == args.any { it in ['-st', '--stacktrace'] }
        constructed.last().tool.showStacktraces() == expected
        contexts.last().stacktrace() == expected

        where:
        args                                                    | expected
        ['resolve', 'work']                                      | false
        ['-q', 'resolve', 'work']                                | false
        ['--stacktrace', 'resolve', 'work']                       | true
        ['resolve', 'work', '--stacktrace']                       | true
        ['-st', 'resolve', 'work']                                | true
        ['resolve', 'work', '-st']                                | true
        ['-q', 'resolve', 'work', '-st']                          | true
        ['-st', 'resolve', 'work', '-q']                          | true
        ['-v', 'resolve', 'work']                                 | true
        ['resolve', 'work', '-vv']                                | true
        ['-st', '-vv', 'resolve', 'work']                         | true
        ['-vv', 'resolve', '-st', 'work']                         | true
        ['-v', 'resolve', 'work', '-v', '-st']                     | true
    }

    def 'explicit stacktrace does not replace verbosity fallback or bypass its validation'() {
        expect:
        run(['-st', 'resolve', 'work'], [SCHELM_VERBOSITY: 'trace']) == 0
        contexts.last().level == DiagnosticLevel.TRACE
        contexts.last().stacktrace()
        run(['-st', 'resolve', 'work'], [SCHELM_VERBOSITY: 'INVALID']) == 2
        run(['-q', '-st', 'resolve', 'work'], [SCHELM_VERBOSITY: 'INVALID']) == 0
        contexts.last().level == DiagnosticLevel.ERROR
        contexts.last().stacktrace()
    }

    def 'the callable host applies the trace policy to recognized flags on parser failure: #flags'() {
        given:
        def stdout = new ByteArrayOutputStream()
        def stderr = new ByteArrayOutputStream()

        when:
        int status = io.schelm.cli.SchelmCli.run((flags + ['resolve', 'work', '--unrecognized']) as String[],
                new PrintStream(stdout), new PrintStream(stderr), [:],
                { selected -> throw new AssertionError('The handler factory must stay lazy') })

        then:
        status == 2
        stdout.size() == 0
        stderr.toString('UTF-8').contains('Invalid command arguments')
        stderr.toString('UTF-8').contains('UnmatchedArgumentException') == technical

        where:
        flags         || technical
        []            || false
        ['-q']        || false
        ['-v']        || true
        ['-vv']       || true
        ['-q', '-st'] || true
    }

    def 'multi-character stacktrace alias remains a separate token from POSIX verbose clusters'() {
        expect:
        run(['-vvst', 'resolve', 'work']) == 2
        constructed.empty
        handled.empty
    }

    def 'stacktrace presence normalizes locally without parser state or an extra source fallback'() {
        when:
        def completed = construct(InvocationCli.grammar(out, err).parseArgs('-q', 'resolve', 'work', '-st'), [:])

        then:
        completed.model.tool.level == DiagnosticLevel.ERROR
        completed.model.tool.stacktrace
        completed.sources['/tool/stacktrace'] == 'argv'
        completed.model.tool.class.declaredFields.every { !it.type.name.startsWith('picocli.') }
        ToolScope.Create.With().level == ToolScope.DEFAULT_LEVEL
        !ToolScope.Create.With().stacktrace
    }

    def 'resolve dispatches without requiring a target or stage on a dormant render'() {
        expect:
        run(['resolve', 'work']) == 0
        handled.first().is(constructed.first().resolve)
        def dormant = constructed.first().render
        dormant.invocation.is(constructed.first())
        KlumObjectSupport.of(dormant).validation.result.issues.empty
    }

    def 'ordinary verification runs after successful construction and after a Struct input rejection'() {
        given:
        assert run(['resolve', 'work']) == 0

        when:
        GitOpsDescriptor.Create.With()

        then:
        thrown(KlumValidationException)

        when:
        InvocationCli.CORE.construct(InvocationCli.grammar(out, err).parseArgs('resolve', 'work'),
                [resolve: [unknown: 'SYNTHETIC_SECRET']], { bound -> probe.applyDiagnostics(bound, [:]) })

        then:
        def failure = thrown(InputFailure)
        failure.message == 'Unadmitted input for unknown'
        failure.cause instanceof KlumModelException

        when:
        GitOpsDescriptor.Create.With()

        then:
        thrown(KlumValidationException)
    }

    def 'selected invocation constraints block handler allocation'() {
        expect:
        run(['render', 'work', '--stage', 'test', '--output', ' ']) == 3
        dependencies.empty
        handled.empty
        constructed.empty
        output.toString().empty
        !diagnostic.toString().contains('Assertion')
    }

    @Unroll
    def 'explicit empty required values fail safely: #args'() {
        expect:
        run(args) == 3
        handled.empty
        output.toString().empty

        where:
        args << [['resolve', ''], ['render', 'work', '--stage', ''],
                 ['render', 'work', '--stage', 'test', '--output=']]
    }

    @Unroll
    def 'diagnostic flags combine occurrences across the selected path: #before #after -> #level'() {
        expect:
        run(before + ['resolve', 'work'] + after) == 0
        contexts*.level == [level]
        constructed.first().tool.level == level

        where:
        before                 | after                                      | level
        ['-v']                 | []                                         | DiagnosticLevel.DEBUG
        []                     | ['--verbose']                              | DiagnosticLevel.DEBUG
        ['-vv']                | []                                         | DiagnosticLevel.TRACE
        []                     | ['-vv']                                    | DiagnosticLevel.TRACE
        ['-v', '-v']           | []                                         | DiagnosticLevel.TRACE
        []                     | ['--verbose', '--verbose']                 | DiagnosticLevel.TRACE
        ['-v']                 | ['-v']                                     | DiagnosticLevel.TRACE
        ['--verbose']          | ['--verbose']                              | DiagnosticLevel.TRACE
        ['-v']                 | ['--verbose']                              | DiagnosticLevel.TRACE
        ['--verbose']          | ['-v']                                     | DiagnosticLevel.TRACE
        ['-vv']                | ['--verbose', '-v', '-vv']                  | DiagnosticLevel.TRACE
        []                     | ['--verbose', '--verbose', '--verbose']    | DiagnosticLevel.TRACE
        ['-q']                 | []                                         | DiagnosticLevel.ERROR
        []                     | ['--quiet']                                | DiagnosticLevel.ERROR
        ['--quiet']            | ['-q']                                     | DiagnosticLevel.ERROR
    }

    @Unroll
    def 'quiet and verbose conflict without last-wins across both scopes: #before #after'() {
        expect:
        run(before + ['resolve', 'work'] + after, [SCHELM_VERBOSITY: 'trace']) == 2
        constructed.empty
        handled.empty
        output.toString().empty
        diagnostic.toString().contains('Cannot combine quiet and verbose')

        where:
        before               | after
        ['-q', '-v']         | []
        ['-v', '-q']         | []
        []                   | ['--quiet', '--verbose']
        []                   | ['--verbose', '--quiet']
        ['-q']               | ['-v']
        ['-v']               | ['-q']
        ['--quiet']          | ['-vv']
        ['-vv']              | ['--quiet']
        ['--verbose']        | ['--quiet']
    }

    @Unroll
    def 'semantic fallback uses exact lowercase tokens and argv selection overrides it: #args #env'() {
        expect:
        run(args, env) == status
        (handled ? contexts.last().level : null) == level
        !diagnostic.toString().contains('SYNTHETIC_SECRET')

        where:
        args                                 | env                                     | status | level
        ['resolve', 'work']                   | [:]                                     | 0      | DiagnosticLevel.INFO
        ['resolve', 'work']                   | [SCHELM_VERBOSITY: 'error']              | 0      | DiagnosticLevel.ERROR
        ['resolve', 'work']                   | [SCHELM_VERBOSITY: 'info']               | 0      | DiagnosticLevel.INFO
        ['resolve', 'work']                   | [SCHELM_VERBOSITY: 'debug']              | 0      | DiagnosticLevel.DEBUG
        ['resolve', 'work']                   | [SCHELM_VERBOSITY: 'trace']              | 0      | DiagnosticLevel.TRACE
        ['resolve', 'work']                   | [SCHELM_VERBOSITY: '']                   | 2      | null
        ['resolve', 'work']                   | [SCHELM_VERBOSITY: 'INFO']               | 2      | null
        ['resolve', 'work']                   | [SCHELM_VERBOSITY: 'Debug']              | 2      | null
        ['resolve', 'work']                   | [SCHELM_VERBOSITY: ' info']              | 2      | null
        ['resolve', 'work']                   | [SCHELM_VERBOSITY: 'info ']              | 2      | null
        ['resolve', 'work']                   | [SCHELM_VERBOSITY: ' ']                  | 2      | null
        ['resolve', 'work']                   | [SCHELM_VERBOSITY: 'quiet']              | 2      | null
        ['resolve', 'work']                   | [SCHELM_VERBOSITY: 'normal']             | 2      | null
        ['resolve', 'work']                   | [SCHELM_VERBOSITY: 'SYNTHETIC_SECRET']    | 2      | null
        ['resolve', 'work', '-v']             | [SCHELM_VERBOSITY: 'error']              | 0      | DiagnosticLevel.DEBUG
        ['resolve', 'work', '-v']             | [SCHELM_VERBOSITY: 'trace']              | 0      | DiagnosticLevel.DEBUG
        ['resolve', 'work', '-vv']            | [SCHELM_VERBOSITY: 'error']              | 0      | DiagnosticLevel.TRACE
        ['resolve', 'work', '-q']             | [SCHELM_VERBOSITY: 'trace']              | 0      | DiagnosticLevel.ERROR
        ['resolve', 'work', '-q']             | [SCHELM_VERBOSITY: '']                   | 0      | DiagnosticLevel.ERROR
        ['resolve', 'work', '-v']             | [SCHELM_VERBOSITY: 'invalid']            | 0      | DiagnosticLevel.DEBUG
        ['render', 'work']                    | [SCHELM_ENVIRONMENT: 'test']             | 0      | DiagnosticLevel.INFO
    }

    @Unroll
    def 'help and argv normalization never read an unused fallback: #args'() {
        given:
        Map<String, String> unused = Mock()

        when:
        int result = run(args, unused)

        then:
        result == status
        0 * unused._

        where:
        args                                    | status
        ['--help']                              | 0
        ['schemas', '--help']                   | 0
        ['schemas', '--version']                | 0
        ['render', '--version']                 | 0
        ['-q', 'render', '-vv', '--help']        | 0
        ['resolve', 'work', '-v']                | 0
        ['-vv', 'resolve', 'work', '--verbose']  | 0
        ['resolve', 'work', '-q']                | 0
        ['-q', 'resolve', 'work', '-v']          | 2
    }

    @Unroll
    def 'stage and output aliases coexist with diagnostics: #stageOption #destination #diagnostics'() {
        expect:
        run(['render', 'checkout with spaces', stageOption, 'dev', destination, 'output with spaces'] + diagnostics) == 0
        handled.first().stage == 'dev'
        handled.first().output == 'output with spaces'
        contexts.first().stacktrace() == !diagnostics.empty

        where:
        stageOption | destination | diagnostics
        '-s'        | '-o'        | []
        '--stage'   | '-o'        | ['-st']
        '-s'        | '--output'  | ['-st']
        '--stage'   | '--output'  | ['--stacktrace']
    }

    def 'source labels distinguish env and semantic default from parser matches'() {
        when:
        def envRequest = construct(InvocationCli.grammar(out, err).parseArgs('resolve', 'work'),
                [SCHELM_VERBOSITY: 'debug'])
        def defaultRequest = construct(InvocationCli.grammar(out, err).parseArgs('resolve', 'work'), [:])

        then:
        envRequest.model.tool.level == DiagnosticLevel.DEBUG
        envRequest.sources['/tool/level'] == 'SCHELM_VERBOSITY'
        defaultRequest.model.tool.level == DiagnosticLevel.INFO
        defaultRequest.sources['/tool/level'] == 'schema-default'
        handled.empty
    }

    def 'enum admission uses Struct tokens rather than raw enums or constant names'() {
        expect:
        ToolScope.Create.FromStruct([level: 'debug']).level == DiagnosticLevel.DEBUG

        when:
        ToolScope.Create.FromStruct([level: 'DEBUG'])

        then:
        thrown(RuntimeException)

        when:
        ToolScope.Create.FromStruct([level: DiagnosticLevel.DEBUG])

        then:
        thrown(RuntimeException)
    }

    def 'fresh invocations reset selected path defaults and source records'() {
        expect:
        run(['-vv', 'render', 'a', '-s', 'test', '-v']) == 0
        run(['resolve', 'b']) == 0
        constructed.size() == 2
        !constructed[0].is(constructed[1])
        handled*.class == [RenderInvocation, ResolveInvocation]
        contexts*.level == [DiagnosticLevel.TRACE, DiagnosticLevel.INFO]
        constructed[1].resolve.target == 'b'
        !constructed[0].render.is(constructed[1].render)
        constructed[1].render.stage == null
    }

    @Unroll
    def 'syntax failures do not echo arbitrary input or invoke handlers: #args'() {
        expect:
        run(args) == 2
        constructed.empty
        handled.empty
        output.toString().empty
        !diagnostic.toString().contains('SYNTHETIC_SECRET')

        where:
        args << [[], ['SYNTHETIC_SECRET'], ['resolve', 'work', '--unknown=SYNTHETIC_SECRET'],
                 ['render', 'work', '--stage', 'test', '--output'],
                 ['resolve', 'work', '--verbosity=debug'],
                 ['resolve', 'work', '--verbose=false'], ['resolve', 'work', '--quiet=false'],
                 ['resolve', 'work', '--verbose=true'], ['resolve', 'work', '--quiet='],
                 ['render', 'work', '-s', 'test', '--stage', 'prod'],
                 ['render', 'work', '-s', 'test', '-o', 'out', '--output', 'other'],
                 ['render', 'work', '--stage', 'test', '--stage', 'prod']]
    }

    def 'end of options and equals syntax preserve literal argv boundaries'() {
        expect:
        run(['resolve', '--', '-checkout with spaces']) == 0
        handled.first().target == '-checkout with spaces'
        run(['render', 'other', '--stage=test', '--output=directory with spaces']) == 0
        handled.last().output == 'directory with spaces'
    }

    def 'argument files stay literal and are never opened'() {
        expect:
        run(['resolve', '@nonexistent arguments file']) == 0
        handled.first().target == '@nonexistent arguments file'
    }

    def 'typed request projection can reuse ordinary structured output without serializing services'() {
        when:
        run(['-v', 'render', 'work', '-s', 'test', '--verbose'])
        def selected = handled.first() as RenderInvocation
        // Explicit acyclic projection: an Owner relationship must not be recursively dumped.
        def json = JsonOutput.toJson([command: 'render', checkout: selected.target,
                                     stage: selected.stage, level: InvocationCli.token(contexts.first().level)])

        then:
        json == '{"command":"render","checkout":"work","stage":"test","level":"trace"}'
    }

    def 'already interrupted invocation starts no Model or dependency work and retains interruption'() {
        when:
        Thread.currentThread().interrupt()
        run(['resolve', 'work'])

        then:
        thrown(java.util.concurrent.CancellationException)
        Thread.currentThread().isInterrupted()
        constructed.empty
        dependencies.empty
        handled.empty

        cleanup:
        Thread.interrupted()
    }

    def 'bounded completion uses production grammar without constructing requests or dependencies'() {
        given:
        def grammar = InvocationCli.grammar(out, err)
        List<CharSequence> commands = []
        List<CharSequence> options = []

        when:
        picocli.AutoComplete.complete(grammar.commandSpec, ['re'] as String[], 0, 2, 2, commands)
        picocli.AutoComplete.complete(grammar.commandSpec, ['render', '--sta'] as String[], 1, 5, 12, options)

        then:
        commands*.toString().containsAll(['solve', 'nder'])
        options*.toString().containsAll(['ge', 'cktrace'])
        constructed.empty
        dependencies.empty
        handled.empty
    }

    def 'unexpected service failure is not mapped to usage and is not printed by the adapter'() {
        given:
        def failing = new InvocationCli({ selected ->
            { context -> throw new IllegalStateException('SYNTHETIC_SECRET') } as InvocationCli.Handler
        })

        when:
        failing.run(['resolve', 'work'] as String[], [:], out, err)

        then:
        thrown(IllegalStateException)
        diagnostic.toString().empty
        output.toString().empty
    }
}
