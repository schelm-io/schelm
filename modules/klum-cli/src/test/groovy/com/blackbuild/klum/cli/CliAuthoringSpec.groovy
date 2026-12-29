// SPDX-License-Identifier: Apache-2.0
package com.blackbuild.klum.cli

import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import picocli.CommandLine
import picocli.CommandLine.Model.OptionSpec
import spock.lang.Specification

class CliAuthoringSpec extends Specification {
    private static Map<String, Object> decode(String text) {
        Object value
        try {
            value = new Load(LoadSettings.builder().setAllowDuplicateKeys(false).build()).loadFromString(text)
        } catch (org.snakeyaml.engine.v2.exceptions.YamlEngineException failure) {
            throw new IllegalArgumentException('Expected a mapping', failure)
        }
        if (!(value instanceof Map)) throw new IllegalArgumentException('Expected a mapping')
        value
    }

    private static CommandLine grammar(Class<?> root = CliAuthoringRoot) {
        def cli = KlumCli.forSchema('notes', 'notes 1', root, Object, { tree -> throw new AssertionError('grammar only') })
        cli.grammar(new PrintWriter(new StringWriter()), new PrintWriter(new StringWriter()),
                { spec -> KlumCli.addSharedOption(spec, 'bundle', 'output', OptionSpec.builder('--quiet')) },
                CliAuthoringSpec::decode)
    }

    def 'supplied fields use structural input names and report their Schema members'() {
        given:
        def command = grammar().subcommands.notes.commandSpec

        expect:
        KlumCli.inputs(command).suppliedMembers([noteInput: '']).contains('note')
        KlumCli.inputs(command).suppliedMembers([note: '']).empty
    }

    def 'subcommands inherit independent automatic policies and explicit syntax wins'() {
        given:
        def cli = grammar()
        def spec = { command -> cli.subcommands[command].commandSpec }

        expect:
        spec('inherited').findOption('--confirmed').names().toList() == ['-c', '--confirmed']
        spec('inherited').findOption('--choice').names().toList() == ['--choice']
        spec('sibling').findOption('-n').names().toList() == ['-n', '--note']
        spec('explicit').findOption('--confirmed') == null
        spec('explicit').findOption('--custom').names().toList() == ['--custom', '-x']
        spec('explicit').findOption('--custom').description().toList() == ['Explicit terminal wording.']
        spec('long-only').findOption('--label').names().toList() == ['--label']
        ['--hidden', '--computed', '--arbitrary', '--received', '--metaClass'].every {
            spec('inherited').findOption(it) == null
        }
    }

    def 'inherited bundled options retain placement and match on both sides of the verb'() {
        given:
        def cli = grammar()
        def parsed = cli.parseArgs(*args)
        def sources = [:]

        expect:
        KlumCli.inputs(parsed.commandSpec()).bind(parsed, [:], sources) == [tag: 'label', bundle: [output: 'chosen']]
        sources == ['/tag': 'argv', '/bundle/output': 'argv']
        cli.subcommands.notes.usageMessage.contains('Shared inputs')

        where:
        args << [['-t', 'label', '-o', 'chosen', 'notes'], ['notes', '--output', 'chosen', '--tag', 'label']]
    }

    def 'compiled typed virtual setter consumes a YAML mapping through FromStruct'() {
        given:
        def cli = grammar()
        def parsed = cli.parseArgs('notes', '--note={text: hello}').subcommand()
        def sources = [:]

        when:
        def body = KlumCli.inputs(parsed.commandSpec()).bind(parsed, [:], sources)
        def model = CliAuthoringFixture.Create.FromStruct(body)

        then:
        body == [noteInput: [text: 'hello']]
        model.received == 'hello'
        sources == ['/notes/noteInput': 'argv']
        cli.subcommands.notes.usageMessage.contains('Apply a nested note.')
        cli.subcommands.notes.usageMessage.contains('Note containing the text to apply.')
        !cli.subcommands.notes.usageMessage.contains('--noteInput')
    }

    def 'CLI-only input rejects config presence before an argv override can replace it'() {
        given:
        def cli = grammar()
        def parsed = cli.parseArgs('notes', *override).subcommand()

        when:
        KlumCli.inputs(parsed.commandSpec()).bind(parsed, [noteInput: rejected], [:])

        then:
        def failure = thrown(KlumCli.InputFailure)
        failure.message == 'Config input is not allowed at /notes/noteInput'
        failure.cause == null
        !Arrays.toString(failure.stackTrace).contains('REJECTED_VALUE')

        where:
        override                          | rejected
        []                                | [text: 'REJECTED_VALUE']
        ['--note={text: allowed}']         | [text: 'REJECTED_VALUE']
        ['--note={text: allowed}']         | false
        []                                | null
    }

    def 'an ordinary CLI-only field rejects config before matching argv'() {
        given:
        def parsed = grammar().parseArgs('notes', '--localCode=chosen').subcommand()
        def inputs = KlumCli.inputs(parsed.commandSpec())
        assert inputs.bind(parsed, [:], [:]) == [localCode: 'chosen']

        when:
        inputs.bind(parsed, [localCode: 'REJECTED_VALUE'], [:])

        then:
        def failure = thrown(KlumCli.InputFailure)
        failure.message.endsWith('/notes/localCode')
        !failure.message.contains('REJECTED_VALUE')
    }

    def 'unsupported source declarations cannot leave a config restriction unenforced'() {
        when:
        grammar(root)

        then:
        def failure = thrown(IllegalStateException)
        failure.message.contains(reason)
        failure.message.contains(command.simpleName)

        where:
        root                     | command                     | reason
        CliUnsupportedSourceRoot | CliUnsupportedSource        | '@CliOnly requires an admitted CLI input'
        CliBundleSourceRoot      | CliBundleSource              | 'Declare @CliOnly on individual bundle inputs'
        CliUnsupportedProfileRoot | CliUnsupportedStructProfile | 'requires identity Struct naming'
    }

    def 'explicit CLI syntax on an unsupported field fails during grammar creation'() {
        when:
        grammar(root)

        then:
        def failure = thrown(IllegalStateException)
        failure.message.contains('@CliSyntax')
        failure.message.contains("int ${command.name}.replicas")
        failure.message.contains('/notes')

        where:
        root                         | command
        CliUnsupportedOptionRoot     | CliUnsupportedOptionFixture
        CliUnsupportedPositionalRoot | CliUnsupportedPositionalFixture
    }

    def 'hidden and unannotated unsupported fields are omitted from the grammar'() {
        given:
        def cli = grammar(CliUnsupportedOptOutRoot)
        def spec = cli.subcommands.notes.commandSpec

        expect:
        spec.findOption('--replicas') == null
        spec.findOption('--port') == null
        spec.positionalParameters().empty
    }

    def 'config eligibility is independent of visibility, and value presence survives argv binding'() {
        given:
        def cli = grammar()
        def parsed = cli.parseArgs('notes', *argv).subcommand()

        when:
        def input = KlumCli.inputs(parsed.commandSpec()).bind(parsed, config, [:])
        def model = CliAuthoringFixture.Create.FromStruct(input)

        then:
        input == expected
        model.confirmed == confirmed
        model.hidden == expected.hidden

        where:
        argv                    | config                        | expected                      | confirmed
        []                      | [:]                           | [:]                           | true
        []                      | [confirmed: false, hidden: ''] | [confirmed: false, hidden: ''] | false
        ['--confirmed=false']   | [confirmed: true]             | [confirmed: false]            | false
        ['--confirmed=true']    | [confirmed: false]            | [confirmed: true]             | true
    }

    def 'invalid boolean and invalid mapping cannot fall back to config or schema defaults'() {
        when:
        grammar().parseArgs('notes', token)

        then:
        thrown(CommandLine.ParameterException)

        where:
        token << ['--confirmed=invalid', '--confirmed=', '--note=invalid', '--note={text: one, text: two}']
    }

    def 'inherited list occurrences replace config in argv order and retain Schema initialization'() {
        given:
        def cli = grammar()
        def parsed = cli.parseArgs(*args)
        def sources = [:]
        def input = KlumCli.inputs(parsed.commandSpec()).bind(parsed, config, sources)

        expect:
        input == expected
        CliAuthoringRoot.Create.FromStruct(input).features == ['schema'] + expected.get('features', [])
        sources == provenance

        where:
        args                                                          | config                 | expected                                 | provenance
        ['-f', 'first', 'notes', '--features=second', '-f', 'third']   | [features: ['config']] | [features: ['first', 'second', 'third']] | ['/features': 'argv']
        ['notes']                                                     | [features: ['config']] | [features: ['config']]                   | [:]
        ['notes']                                                     | [features: []]         | [features: []]                           | [:]
        ['notes']                                                     | [:]                    | [:]                                      | [:]
    }

    def 'a required variadic tail can follow a fixed positional and needs at least one element'() {
        given:
        def cli = grammar(CliRequiredVariadicRoot)

        when:
        def parsed = cli.parseArgs('notes', 'head', 'first', 'second').subcommand()

        then:
        KlumCli.inputs(parsed.commandSpec()).bind(parsed, [:], [:]) ==
                [first: 'head', rest: ['first', 'second']]

        when:
        cli.parseArgs('notes', 'head')

        then:
        thrown(CommandLine.ParameterException)
    }

    def 'a variadic positional conflicts with scalars anywhere in its range'() {
        when:
        grammar(root)

        then:
        def failure = thrown(IllegalStateException)
        failure.message.contains('positional')
        failure.message.contains('rest')
        failure.message.contains('second')

        where:
        root << [CliVariadicFirstRoot, CliVariadicLastRoot]
    }

    def 'conflicting grammar fails before parsing help and identifies the declarations'() {
        when:
        grammar(root).parseArgs('conflict', '--help')

        then:
        def failure = thrown(IllegalStateException)
        failure.message.contains(name)
        failure.message.contains(first)
        failure.message.contains(second)
        failure.message.contains('conflict')

        where:
        root                         | name          | first                      | second
        CliCollidingAliasesRoot      | '-e'          | 'environment'              | 'endpoint'
        CliCollidingBundleRoot       | '-o'          | 'output'                   | 'other'
        CliCollidingHelpRoot         | '--help'      | 'built-in --help'          | 'help'
        CliCollidingVersionRoot      | '--version'   | 'built-in --version'       | 'version'
        CliCollidingDiagnosticsRoot  | '--quiet'     | 'CliAuthoringBundle.output'| 'label'
        CliCollidingPropertiesRoot   | 'noteInput'   | 'note'                     | 'entry'
    }

    def 'child options cannot shadow an effective spelling added by a root hook'() {
        given:
        def cli = KlumCli.forSchema('notes', 'notes 1', CliAuthoringRoot, Object,
                { tree -> throw new AssertionError('grammar only') })

        when:
        cli.grammar(new PrintWriter(new StringWriter()), new PrintWriter(new StringWriter()), { root ->
            root.optionsCaseInsensitive(true).addOption(OptionSpec.builder('--CONFIRMED').build())
        }, CliAuthoringSpec::decode)

        then:
        def failure = thrown(IllegalStateException)
        failure.message.contains('CLI option --confirmed conflicts in notes notes')
        failure.message.contains('--CONFIRMED')
    }
}
