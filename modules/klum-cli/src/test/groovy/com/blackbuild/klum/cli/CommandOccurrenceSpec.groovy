// SPDX-License-Identifier: Apache-2.0
package com.blackbuild.klum.cli

import com.blackbuild.klum.ast.Builder
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.Owner
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import com.blackbuild.klum.ast.runtime.validation.KlumValidationException
import picocli.CommandLine
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag

class CommandOccurrenceSpec extends Specification {
    final StringWriter output = new StringWriter()
    final StringWriter diagnostic = new StringWriter()
    final PrintWriter out = new PrintWriter(new BufferedWriter(output))
    final PrintWriter err = new PrintWriter(new BufferedWriter(diagnostic))

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/klum-cli/README.md#dispatch-a-command-and-return-status')
    @Issue('https://github.com/schelm-io/schelm/issues/133')
    def 'status and st share the completed occurrence and return the handler status'() {
        given:
        def cli = KlumCli.forSchema('word-tool', 'word-tool 1', OccurrenceRoot, OccurrenceRequest,
                { tree -> OccurrenceRoot.Create.FromStruct(tree) })
        def config = { [defaults: [:]] }

        when:
        def completed = cli.prepare(cli.grammar(out, err), argv as String[], config, {}).get()
        int status = cli.dispatch(completed, out, err, { selected ->
            { PrintWriter stdout, PrintWriter stderr ->
                def root = selected.invocation
                stdout.println("status ${root.workspace} ${root.dryRun} [${root.label}] ${root.defaults.zone}")
                return 7
            } as KlumCli.Handler
        })

        then:
        completed.command() == 'status'
        completed.selected.is(completed.model.status)
        status == 7
        output.toString().readLines() == ['status . false [] local']
        diagnostic.toString().empty

        where:
        argv << [['--label=', 'status'], ['st', '--label=']]
    }

    def 'a spelling selects one canonical field even when two commands use the same request type'() {
        given:
        List<Map> constructed = []
        def cli = KlumCli.forSchema('workbench', 'workbench 1', OccurrenceRoot, OccurrenceRequest, { tree ->
            constructed << tree
            OccurrenceRoot.Create.FromStruct(tree)
        })
        def grammar = cli.grammar(out, err)
        def config = {
            ['workspace-default': 'configured', inspect: ['target-name': 'inspection'], audit: ['target-name': 'audit-default']]
        }

        expect:
        grammar.subcommands.inspect.is(grammar.subcommands.verify)
        !grammar.subcommands.inspect.is(grammar.subcommands.audit)
        grammar.commandSpec.findOption('--workspace-default') == null

        when:
        def inspected = cli.prepare(grammar, ['--workspace=east', 'verify', '--target=jar'] as String[], config, {}).get()
        def audited = cli.prepare(cli.grammar(out, err), ['audit', '--target=source'] as String[], config, {}).get()

        then:
        constructed.size() == 2
        constructed[0].inspect == ['target-name': 'jar']
        constructed[0].audit == ['target-name': 'audit-default']
        !constructed[0].containsKey('verify')
        inspected.command() == 'inspect'
        inspected.selected.is(inspected.model.inspect)
        inspected.selected.invocation.is(inspected.model)
        inspected.sources == ['/workspace': 'argv', '/inspect/target-name': 'argv']
        inspected.model.workspace == 'east'
        inspected.model.auditRequest.target == 'audit-default'
        audited.command() == 'audit'
        audited.selected.is(audited.model.auditRequest)
        audited.sources == ['/audit/target-name': 'argv']
        audited.model.inspect.target == 'inspection'
        audited.model.workspace == 'configured'
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/modules/klum-cli/README.md#author-help-in-the-schema')
    @Issue('https://github.com/schelm-io/schelm/issues/133')
    def 'intentional field help takes precedence over the request type and is shared by the alias'() {
        given:
        def cli = KlumCli.forSchema('workbench', 'workbench 1', OccurrenceRoot, OccurrenceRequest,
                { tree -> throw new AssertionError('help only') })

        when:
        def canonical = cli.grammar(out, err).subcommands.inspect.usageMessage
        def alias = cli.grammar(out, err).subcommands.verify.usageMessage
        def audit = cli.grammar(out, err).subcommands.audit.usageMessage

        then:
        canonical == alias
        canonical.contains('Inspect interactively.')
        !canonical.contains('Inspect one target and show contextual details for interactive users.')
        audit.contains('Examine a target.')
    }

    def 'help and rejected input avoid both config and Model construction'() {
        given:
        def cli = KlumCli.forSchema('workbench', 'workbench 1', OccurrenceRoot, OccurrenceRequest,
                { tree -> throw new AssertionError('No construction') })
        def config = { throw new AssertionError('No config reads') }

        expect:
        cli.prepare(cli.grammar(out, err), ['verify', '--help'] as String[], config, {}).empty
        cli.prepare(cli.grammar(out, err), ['verify', '--version'] as String[], config, {}).empty

        when:
        cli.prepare(cli.grammar(out, err), ['verify', '--unknown'] as String[], config, {})

        then:
        thrown(CommandLine.ParameterException)

        when:
        cli.prepare(cli.grammar(out, err), [] as String[], config, {})

        then:
        thrown(KlumCli.InputFailure)
    }

    def 'alias config keys are rejected with the canonical key before construction'() {
        given:
        def cli = KlumCli.forSchema('workbench', 'workbench 1', OccurrenceRoot, OccurrenceRequest,
                { tree -> throw new AssertionError('No construction') })

        when:
        cli.prepare(cli.grammar(out, err), [spelling] as String[], { [verify: [:]] }, {})

        then:
        def problem = thrown(KlumCli.InputFailure)
        problem.message == "Use the canonical config key 'inspect' instead of alias 'verify'"

        where:
        spelling << ['inspect', 'verify', 'audit']
    }

    def 'declarations with conflicting roles or names fail before parsing'() {
        when:
        KlumCli.forSchema('workbench', 'workbench 1', root, OccurrenceRequest,
                { tree -> throw new AssertionError('No construction') }).grammar(out, err)

        then:
        def problem = thrown(IllegalStateException)
        problem.message.contains(message)

        where:
        root                        | message
        InheritedKeyCollision       | "CLI name 'reserved' conflicts"
        VirtualKeyCollision         | "CLI name 'virtual-name' conflicts"
        ConfigOperationCollision    | "CLI name 'endpoint' conflicts"
        ConfigCommandCollision      | "CLI name 'reset' conflicts"
        ConstructionKeyCollision    | "CLI name 'site-key' conflicts"
        CommandAliasCollision       | "CLI name 'audit' conflicts"
        RepeatedAlias               | "CLI name 'verify' conflicts"
        RepeatedCanonicalSpelling   | "CLI name 'inspect' conflicts"
        InvalidSpelling             | "Invalid CLI command spelling 'verify now'"
        InvalidCanonical            | "Invalid CLI command spelling '1inspect'"
        DualRole                    | 'Conflicting @CliCommand and @CliScope roles'
        InheritedCommand            | 'inherited declarations are unsupported'
        IgnoredCommand              | 'requires a direct admitted invocation field'
        IncorrectRequestType       | 'of a concrete request Schema'
    }

    def 'validation of an additional inherited shared scope precedes handler lookup'() {
        given:
        def cli = KlumCli.forSchema('workbench', 'workbench 1', OccurrenceRoot, OccurrenceRequest,
                { tree -> OccurrenceRoot.Create.FromStruct(tree) })
        def config = { [defaults: [:]] }

        expect:
        cli.prepare(cli.grammar(out, err), ['verify', '--target=jar'] as String[], config, {}).present

        when:
        def invalid = cli.prepare(cli.grammar(out, err),
                ['verify', '--target=jar', '--region=reserved'] as String[], config, {}).get()
        cli.dispatch(invalid, out, err, { throw new AssertionError('No handler lookup') })

        then:
        def failure = thrown(KlumValidationException)
        failure.validationResults*.issues.flatten()*.member == ['region']
    }
}

@DSL
class OccurrenceSettings {
    @CliScope('Shared defaults') OccurrenceDefaults defaults
    @CliScope('Regional settings') RegionalSettings regionPolicy
}

@DSL
class OccurrenceRoot extends OccurrenceSettings {
    String workspace = '.'

    @CliSyntax(options = '--dry-run')
    boolean dryRun

    String label = 'default'

    @Builder.Method @Struct.Name('workspace-default')
    void setWorkspaceDefault(String value) { workspace = value }

    @CliCommand(aliases = 'st') StatusOccurrenceRequest status

    /** Inspect one target and show contextual details for interactive users. */
    @CliHelp('Inspect interactively.')
    @CliCommand(aliases = 'verify') OccurrenceRequest inspect

    @CliCommand @Struct.Name('audit') OccurrenceRequest auditRequest
}

@DSL
class OccurrenceDefaults {
    String zone = 'local'
}

@DSL
class RegionalSettings {
    @Validate({ it != 'reserved' })
    String region
}

@DSL
@CliHelp('Examine a target.')
class OccurrenceRequest {
    @Owner OccurrenceRoot invocation
    @Struct.Name('target-name') String target
}

@DSL
class StatusOccurrenceRequest extends OccurrenceRequest {}

@DSL
class InheritedConfig {
    @Struct.Name('reserved') String internal
}

@DSL
class InheritedKeyCollision extends InheritedConfig {
    @CliCommand(aliases = 'reserved') OccurrenceRequest inspect
}

@DSL
class VirtualKeyCollision {
    @Field @Struct.Name('virtual-name')
    void update(OccurrenceDefaults value) {}

    @CliCommand(aliases = 'virtual-name') OccurrenceRequest inspect
}

@DSL
class ConfigOperationCollision {
    @Builder.Method
    void endpoint(String value) {}

    @CliCommand(aliases = 'endpoint') OccurrenceRequest inspect
}

@DSL
class ConfigCommandCollision {
    @Builder.Method
    void reset() {}

    @CliCommand(aliases = 'reset') OccurrenceRequest inspect
}

@DSL
class ConstructionKeyCollision {
    @Key @Struct.Name('site-key') String id
    @CliCommand(aliases = 'site-key') OccurrenceRequest inspect
}

@DSL
class CommandAliasCollision {
    @CliCommand(aliases = 'audit') OccurrenceRequest inspect
    @CliCommand @Struct.Name('audit') OccurrenceRequest auditRequest
}

@DSL
class RepeatedAlias {
    @CliCommand(aliases = ['verify', 'verify']) OccurrenceRequest inspect
}

@DSL
class RepeatedCanonicalSpelling {
    @CliCommand(aliases = 'inspect') OccurrenceRequest inspect
}

@DSL
class InvalidSpelling {
    @CliCommand(aliases = 'verify now') OccurrenceRequest inspect
}

@DSL
class InvalidCanonical {
    @CliCommand @Struct.Name('1inspect') OccurrenceRequest inspect
}

@DSL
class DualRole {
    @CliCommand @CliScope('Inputs') OccurrenceRequest inspect
}

@DSL
class InheritedCommand extends OccurrenceRoot {}

@DSL
class IgnoredCommand {
    @CliCommand @Struct.Ignore OccurrenceRequest inspect
}

@DSL
class IncorrectRequestType {
    @CliCommand OccurrenceDefaults inspect
}
