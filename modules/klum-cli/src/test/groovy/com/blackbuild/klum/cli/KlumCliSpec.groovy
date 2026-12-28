// SPDX-License-Identifier: Apache-2.0
package com.blackbuild.klum.cli

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import com.blackbuild.klum.ast.runtime.KlumModelException
import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import com.blackbuild.klum.ast.runtime.StructuredInputFailure
import com.blackbuild.klum.ast.runtime.validation.KlumValidationException
import picocli.CommandLine
import picocli.CommandLine.Model.CommandSpec
import picocli.CommandLine.Model.OptionSpec
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag

class KlumCliSpec extends Specification {
    final StringWriter contents = new StringWriter()
    final PrintWriter out = new PrintWriter(contents)
    final PrintWriter err = new PrintWriter(new StringWriter())

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/klum-cli/README.md#author-a-command')
    @Issue(['https://github.com/schelm-io/schelm/issues/108', 'https://github.com/schelm-io/schelm/issues/117'])
    def 'a compiled Echo Schema supplies generated help and a typed request'() {
        given:
        List<EchoRequest> allocated = []
        def cli = new KlumCli<>('word-tool', 'word-tool 1', EchoInvocation, [echo: EchoRequest],
                { tree -> EchoInvocation.Create.FromStruct(tree) },
                { model -> [echo: model.echo] },
                { model -> [] })

        expect:
        cli.prepare(['echo', '--help'] as String[], out, err).empty
        contents.toString().contains('Print one message.')
        contents.toString().contains('Message to print.')
        contents.toString().contains('--uppercase')

        when:
        contents.buffer.setLength(0)
        def request = cli.prepare(['echo', 'hello', '--uppercase', '--label='] as String[], out, err).get()
        cli.dispatch(request, out, err, { EchoRequest selected ->
            allocated << selected
            return { PrintWriter output, PrintWriter diagnostic ->
                output.println(selected.uppercase ? selected.message.toUpperCase(Locale.ROOT) : selected.message)
            } as KlumCli.Handler
        })

        then:
        allocated == [request.model.echo]
        allocated.first().label == ''
        contents.toString().readLines() == ['HELLO']
    }

    def 'help and version skip config and construction and ordinary calls construct once'() {
        given:
        int configReads = 0
        int constructions = 0
        def cli = echoCli { tree -> constructions++; EchoInvocation.Create.FromStruct(tree) }
        def config = { configReads++; [echo: [uppercase: true]] }

        expect:
        cli.prepare(cli.grammar(out, err), args as String[], config, { bound -> }).empty
        configReads == 0
        constructions == 0

        when:
        def completed = cli.prepare(cli.grammar(out, err), ['echo', 'hello', '--uppercase=false'] as String[],
                config, { bound -> }).get()

        then:
        configReads == 1
        constructions == 1
        !completed.selected.uppercase

        where:
        args << [['--version'], ['echo', '--help']]
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/klum-cli/README.md#repeat-options-and-accept-variadic-operands')
    @Issue('https://github.com/schelm-io/schelm/issues/117')
    def 'a check Schema admits ordered products and expressions with a bare boolean alias'() {
        given:
        def cli = checkCli()

        expect:
        cli.prepare(['check', '--help'] as String[], out, err).empty
        contents.toString().contains('Products to check.')
        contents.toString().contains('Expression to evaluate.')

        when:
        def completed = cli.prepare(
                ['check', 'alpha', 'beta', '-e', 'first', '-e', 'second', '-a'] as String[], out, err).get()

        then:
        completed.selected.products == ['alpha', 'beta']
        completed.selected.expressions == ['first', 'second']
        completed.selected.all
        completed.sources == [products: 'argv', expressions: 'argv', all: 'argv']
    }

    def 'collection and boolean input follows argv, config and Schema presence'() {
        given:
        def cli = checkCli()
        Map input

        when:
        def completed = cli.prepare(cli.grammar(out, err), (['check'] + argv) as String[],
                { [check: config] }, { bound -> input = bound.input().check }).get()

        then:
        completed.selected.products == products
        completed.selected.expressions == expressions
        completed.selected.all == all
        input.containsKey('eval') == supplied
        completed.sources().containsKey('expressions') == argvExpressions

        where:
        argv                               | config                                                | products | expressions | all   | supplied | argvExpressions
        []                                 | [:]                                                   | []       | []          | false | false    | false
        []                                 | [products: ['file'], eval: ['config'], all: true]      | ['file'] | ['config']  | true  | true     | false
        []                                 | [eval: []]                                            | []       | []          | false | true     | false
        ['argv', '-e', '', '-a=false']      | [products: ['file'], eval: ['config'], all: true]      | ['argv'] | ['']        | false | true     | true
        ['-a', 'true', 'argv', '-e', 'a,b'] | [:]                                                   | ['argv'] | ['a,b']     | true  | true     | true
        ['-a', 'false', 'argv']            | [all: true]                                           | ['argv'] | []          | false | false    | false
        ['-a', 'argv', '--', '-e']         | [:]                                                   | ['argv', '-e'] | []    | true  | false    | false
    }

    def 'missing option elements and malformed explicit booleans fail before config'() {
        given:
        def cli = checkCli()

        when:
        cli.prepare(cli.grammar(out, err), (['check'] + argv) as String[], { assert false }, { assert false })

        then:
        thrown(CommandLine.ParameterException)

        where:
        argv << [['-e'], ['-e', '-a'], ['-a='], ['--all=secret'], ['-a', '--all=false']]
    }

    def 'Struct rejections give a bounded member diagnostic and skip handler allocation'() {
        given:
        def cli = windowCli()
        def allocated = []

        when:
        def request = cli.prepare(cli.grammar(out, err), ['open', 'window'] as String[],
                { config }, { bound -> }).get()
        cli.dispatch(request, out, err, { allocated << it; assert false })

        then:
        def failure = thrown(KlumCli.InputFailure)
        failure.message.startsWith(message)
        !failure.message.contains('SYNTHETIC_SECRET')
        failure.message.length() <= 240
        failure.message.readLines().size() == 1
        !failure.message.contains('\u001b')
        failure.cause instanceof KlumModelException
        allocated.empty

        where:
        config                                                                       | message
        [settings: [:], unknown: 'SYNTHETIC_SECRET']                                 | 'Unadmitted input for unknown'
        [settings: [:], (23): 'SYNTHETIC_SECRET']                                    | 'Invalid input value'
        [settings: [:], open: [unknown: 'SYNTHETIC_SECRET']]                          | 'Unadmitted input for unknown'
        [settings: [:], later: [output: [unknown: 'SYNTHETIC_SECRET']]]               | 'Unadmitted input for unknown'
        [settings: [:], later: [retries: 'SYNTHETIC_SECRET']]                          | 'Invalid input value for retries'
        [settings: [:], later: [weights: [SYNTHETIC_SECRET: 'invalid']]]              | 'Invalid input value for weights'
        [settings: [:], later: [targets: [SYNTHETIC_SECRET: [unknown: 'invalid']]]]   | 'Unadmitted input for unknown'
        [settings: [:], open: [('bad\n\u001b' + 'x' * 300): 'SYNTHETIC_SECRET']]     | 'Unadmitted input for bad'
    }

    def 'an unlocated rejection of the factory Schema declaration remains a model exception'() {
        given:
        def cli = new KlumCli<>('word-tool', 'word-tool 1', InvalidKeyInvocation, [check: CheckRequest],
                { tree -> InvalidKeyInvocation.Create.FromStruct(tree) },
                { model -> [check: model.check] }, { model -> [] })

        when:
        cli.prepare(['check'] as String[], out, err)

        then:
        def failure = thrown(KlumModelException)
        failure.structuredInputFailure.category == StructuredInputFailure.Category.UNADMITTED_INPUT
        failure.structuredInputFailure.pointer == null
    }

    def 'a factory exception without structured admission facts propagates unchanged'() {
        given:
        def fault = new KlumModelException('factory defect')
        def cli = echoCli { tree -> throw fault }

        when:
        cli.prepare(['echo', 'hello'] as String[], out, err)

        then:
        def failure = thrown(KlumModelException)
        failure.is(fault)
    }

    def 'a selected Struct setter fault retains its invocation failure category'() {
        given:
        def cli = windowCli()

        when:
        cli.prepare(cli.grammar(out, err), ['open', 'window'] as String[],
                { [settings: [:], later: [fail: [text: 'valid payload']]] }, { bound -> })

        then:
        def failure = thrown(KlumModelException)
        failure.structuredInputFailure.category == StructuredInputFailure.Category.SELECTED_INVOCATION_FAILED
        failure.cause instanceof IllegalStateException
    }

    def 'a handler exception propagates unchanged'() {
        given:
        def cli = checkCli()
        def completed = cli.prepare(['check'] as String[], out, err).get()
        def fault = new KlumModelException('handler defect')

        when:
        cli.dispatch(completed, out, err, { request ->
            { output, diagnostic -> throw fault } as KlumCli.Handler
        })

        then:
        def failure = thrown(KlumModelException)
        failure.is(fault)
    }

    def 'a dormant command rejects CLI-only config before construction'() {
        given:
        def cli = windowCli()
        def config = { [settings: [:], later: [code: 'SYNTHETIC_SECRET']] }

        when:
        cli.prepare(cli.grammar(out, err), ['open', 'window'] as String[], config, { bound -> })

        then:
        def failure = thrown(KlumCli.InputFailure)
        failure.message == 'Config input is not allowed at /later/code'
    }

    def 'shared and selected constraints are verified before dispatch'() {
        given:
        def cli = windowCli()

        when:
        cli.prepare(cli.grammar(out, err), argv as String[], { config }, { bound -> })

        then:
        def failure = thrown(KlumValidationException)
        failure.validationResults*.issues.flatten()*.member == [member]

        where:
        argv                                            | config                        | member
        ['open', 'window', '--placement=reserved']      | [settings: [:]]               | 'placement'
        ['open', ' ']                                  | [settings: [:]]               | 'name'
        ['open', 'window']                             | [:]                           | 'settings'
    }

    def 'only supplied dormant findings can block the selected command'() {
        given:
        def cli = windowCli()

        when:
        def completed = cli.prepare(cli.grammar(out, err), ['open', 'window'] as String[],
                { [settings: [:], later: [tag: 'ordinary']] },
                { bound -> }).get()

        then:
        completed.selected.is(completed.model.open)
        KlumObjectSupport.of(completed.model.later).validation.result.issues*.member == ['title']

        when:
        cli.prepare(cli.grammar(out, err), ['open', 'window'] as String[],
                { [settings: [:], later: [tag: 'reserved']] }, { bound -> })

        then:
        def failure = thrown(KlumValidationException)
        failure.validationResults*.issues.flatten()*.member as Set == ['title', 'tag'] as Set
    }

    def 'dormant constraints also check supplied Struct-only fields and bundle members'() {
        given:
        def cli = windowCli()

        when:
        cli.prepare(cli.grammar(out, err), ['open', 'window'] as String[],
                { [settings: [:], later: dormant] }, { bound -> })

        then:
        def failure = thrown(KlumValidationException)
        failure.validationResults*.issues.flatten()*.member.contains(member)

        where:
        dormant                           | member
        [retries: 10]                     | 'retryCount'
        [output: [stage: 'reserved']]     | 'destination'
    }

    def 'a clean selected path passes at the lowest configured threshold'() {
        given:
        def cli = windowCli()
        def completed = cli.prepare(cli.grammar(out, err), ['open', 'window'] as String[],
                { [settings: [:]] }, { bound -> }).get()

        when:
        cli.verifySelected(completed.model, completed.selected, Validate.Level.NONE)

        then:
        noExceptionThrown()
    }

    def 'parser match controls preserve false zero empty String and empty collection without product flags'() {
        given:
        def grammar = CommandSpec.create().name('mapping-control')
        grammar.addOption(OptionSpec.builder('--enabled').type(Boolean).arity('1').build())
        grammar.addOption(OptionSpec.builder('--count').type(Integer).arity('1').build())
        grammar.addOption(OptionSpec.builder('--text').type(String).arity('1').build())
        grammar.addOption(OptionSpec.builder('--values').type(String[]).arity('0..*').build())
        def parsed = new CommandLine(grammar).parseArgs('--enabled=false', '--count=0', '--text=', '--values')
        Map supplied = [:]
        ['enabled', 'count', 'text', 'values'].each { key ->
            if (parsed.hasMatchedOption('--' + key)) supplied[key] = parsed.matchedOptionValue('--' + key, null)
        }
        supplied.values = (supplied.values as String[]).toList()

        when:
        def model = PresenceValues.Create.FromStruct(supplied)

        then:
        parsed.hasMatchedOption('--values')
        supplied == [enabled: false, count: 0, text: '', values: []]
        !model.enabled
        model.count == 0
        model.text == ''
        model.values.empty
        !new CommandLine(CommandSpec.create()).parseArgs().hasMatchedOption('--values')
    }

    def 'false zero empty String and explicitly empty collection survive source composition'() {
        given:
        Map lower = [enabled: true, count: 3, text: 'lower', values: ['lower']]
        Map explicit = [enabled: false, count: 0, text: '', values: []]
        // A source merger replaces supplied keys BEFORE Struct population; no truthy fallback or sequential overlay.
        Map composed = lower + explicit

        when:
        def model = PresenceValues.Create.FromStruct(composed)

        then:
        !model.enabled
        model.count == 0
        model.text == ''
        model.values.empty
        PresenceValues.Create.FromStruct([:]).values == model.values
        PresenceValues.Create.FromStruct([:]).text == 'fallback'
        // Only the composition boundary needs to distinguish these two inputs.
        explicit.containsKey('values')
        !([:].containsKey('values'))

        when:
        def sequential = PresenceValues.Create.FromStruct(lower) { applyStruct(explicit) }

        then:
        sequential.values == ['lower'] // empty Struct collections do not clear earlier population
    }

    private static KlumCli<CheckInvocation, CheckRequest> checkCli() {
        new KlumCli<>('word-tool', 'word-tool 1', CheckInvocation, [check: CheckRequest],
                { tree -> CheckInvocation.Create.FromStruct(tree) },
                { model -> [check: model.check] }, { model -> [] })
    }

    private static KlumCli<EchoInvocation, EchoRequest> echoCli(java.util.function.Function<Map<String, Object>, EchoInvocation> factory) {
        new KlumCli<>('word-tool', 'word-tool 1', EchoInvocation, [echo: EchoRequest], factory,
                { model -> [echo: model.echo] }, { model -> [] })
    }

    private static KlumCli<WindowInvocation, WindowCommand> windowCli() {
        new KlumCli<>('window-tool', 'window-tool 1', WindowInvocation, [open: OpenWindow, later: LaterWindow],
                { tree -> WindowInvocation.Create.FromStruct(tree) },
                { model -> [open: model.open, later: model.later] },
                { model -> [model.settings] })
    }
}

@DSL
class EchoInvocation {
    EchoRequest echo
}

@DSL
@CliHelp('Print one message.')
class EchoRequest {
    @CliHelp('Message to print.')
    @CliSyntax(position = 0)
    @Struct.Required
    @Validate({ it != null && !it.isBlank() })
    String message

    @CliHelp('Convert the message to uppercase.')
    boolean uppercase

    @CliOnly String label
}

@DSL
class WindowInvocation {
    @Required @CliScope('Shared settings') WindowSettings settings
    OpenWindow open
    LaterWindow later
}

@DSL
class WindowSettings {
    @Validate({ it != 'reserved' })
    String placement
}

@DSL
abstract class WindowCommand {}

@DSL
class OpenWindow extends WindowCommand {
    @CliSyntax(position = 0)
    @Struct.Required
    @Validate({ it != null && !it.isBlank() })
    String name
}

@DSL
class LaterWindow extends WindowCommand {
    @Validate({ it != null && !it.isBlank() })
    String title

    @Validate({ it != 'reserved' })
    String tag

    @Struct.Name('retries')
    @Validate({ it >= 0 && it <= 3 })
    int retryCount

    @CliScope('Dormant output')
    @Struct.Name('output')
    DormantSettings format

    @CliOnly String code

    Map<String, Integer> weights
    Map<String, ReviewTarget> targets

    @Field
    void fail(CliAuthoringNote note) { throw new IllegalStateException('setter defect') }
}

@DSL
class DormantSettings {
    @Struct.Name('stage')
    @Validate({ it != 'reserved' })
    String destination
}

@DSL
class CheckInvocation {
    CheckRequest check
}

@DSL
class CheckRequest {
    @CliHelp('Products to check.')
    @CliSyntax(position = 0)
    List<String> products

    @CliHelp('Expression to evaluate.')
    @CliSyntax(options = ['-e', '--eval'])
    @Struct.Name('eval')
    List<String> expressions

    @CliSyntax(options = ['-a', '--all'])
    Boolean all = false
}

@DSL
class ReviewTarget {
    @Key String name
    String label
}

@DSL
class InvalidKeyInvocation {
    @Key @Struct.Ignore String id
    CheckRequest check
}
