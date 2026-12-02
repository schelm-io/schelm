// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation

import com.blackbuild.klum.ast.Default
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.runtime.validation.KlumValidationException
import groovy.transform.TupleConstructor
import io.schelm.cli.ExitStatus
import picocli.CommandLine
import picocli.CommandLine.Model.*
import java.lang.reflect.Modifier

/** Internal Schema-to-CommandSpec adapter. Every call owns a fresh parse graph and Model. */
final class InvocationCli {
    interface Handler<T extends Operation> {
        void execute(T request, Context context)
    }
    // The positional constructor is sufficient and avoids an invalid primitive type in the Javadoc stub.
    @TupleConstructor(namedVariant = false)
    record Context(DiagnosticLevel level, PrintWriter out, PrintWriter err, boolean stacktrace) {}
    record Completed(Invocation model, Map<String, String> sources) {}
    static class InputFailure extends RuntimeException {
        InputFailure(String message) { super(message) }
    }

    private final Closure<Handler> handlers
    private final Closure levelSelected
    private final Closure failureReported
    private final Closure constructed

    InvocationCli(Closure<Handler> handlers, Closure constructed = {}, Closure levelSelected = { level, stacktrace -> }, Closure failureReported = { failure -> }) {
        this.handlers = handlers
        this.constructed = constructed
        this.levelSelected = levelSelected
        this.failureReported = failureReported
    }

    // All code/alternatives/defaults inspected here belong to the trusted invocation Schema.
    static Map<String, Class> alternatives() {
        def annotation = Invocation.getDeclaredField('commands').getAnnotation(Field)
        (Map<String, Class>) annotation.alternatives().getConstructor(Object, Object).newInstance(null, null).call()
    }

    static List<java.lang.reflect.Field> fields(Class type) {
        if (type == Object) return []
        fields(type.superclass) + type.declaredFields.findAll { !it.synthetic && !Modifier.isStatic(it.modifiers) }
    }

    static String documentation(java.lang.reflect.AnnotatedElement field) {
        // Klum's existing compiled field documentation, when emitted by the schema build.
        def doc = field.annotations.find { it.annotationType().simpleName == 'AnnoDoc' }
        doc == null ? '' : doc.value().toString().split('\\n')[0]
    }

    static String token(Enum value) {
        value.declaringClass.getField(value.name()).getAnnotation(Struct.Name)?.value() ?: value.name()
    }

    static List<String> enumTokens(Class type) { type.enumConstants.collect { token(it) } }

    private static CommandSpec node(String name) {
        def spec = CommandSpec.create().name(name).mixinStandardHelpOptions(true).version('schelm ' + (InvocationCli.package.implementationVersion ?: 'development'))
        spec.usageMessage().width(100).footer('Exit status API: https://github.com/schelm-io/schelm/blob/main/docs/reference/exit-status.md')
        spec
    }

    static CommandLine grammar(PrintWriter out, PrintWriter err) {
        def root = node('schelm')
        // Composition supplies the common scope; children come only from semantic alternatives.
        fields(Invocation).findAll { it.isAnnotationPresent(CliScope) }.each { scope ->
            addParameters(root, scope.type, true)
        }
        addDiagnosticOptions(root)
        alternatives().each { alias, concrete ->
            def child = node(alias)
            def commandDocumentation = documentation(concrete)
            if (commandDocumentation) child.usageMessage().description(commandDocumentation)
            addParameters(child, concrete, false)
            root.addSubcommand(alias, child)
        }
        def cli = new CommandLine(root).setOut(out).setErr(err).setExpandAtFiles(false)
        cli.setColorScheme(CommandLine.Help.defaultColorScheme(CommandLine.Help.Ansi.OFF))
        cli
    }

    private static String description(java.lang.reflect.Field field) {
        def text = documentation(field)
        def defaultRule = field.getAnnotation(Default)
        if (defaultRule != null) {
            // Only this Schema's trusted context-free constant enum default is evaluated for help.
            assert field.type == DiagnosticLevel && !defaultRule.field() && !defaultRule.delegate()
            def value = defaultRule.code().getConstructor(Object, Object).newInstance(null, null).call()
            text += " Semantic default: ${token(value)}."
        }
        text
    }

    private static void addParameters(CommandSpec spec, Class schema, boolean inherited) {
        fields(schema).each { field ->
            def syntax = field.getAnnotation(CliSyntax)
            if (syntax == null) return
            if (syntax.position() >= 0) {
                spec.addPositional(PositionalParamSpec.builder().index(syntax.position().toString())
                        .arity('1').type(String).required(field.isAnnotationPresent(Struct.Required))
                        .paramLabel("<${field.name}>").description(description(field)).build())
            } else {
                def option = OptionSpec.builder(syntax.options()).arity('1').type(String)
                        .required(field.isAnnotationPresent(Struct.Required))
                        .description(description(field)).paramLabel("<${field.name}>")
                if (inherited) option.scopeType(CommandLine.ScopeType.INHERIT)
                spec.addOption(option.build())
            }
        }
    }

    private static void addDiagnosticOptions(CommandSpec root) {
        // Local presentation of ONE semantic field: there is no flag/counter state in the Model.
        def semantic = description(ToolScope.getDeclaredField('level'))
        // Picocli admits attached assignments even with arity 0; these flags accept no value.
        def noValue = { args, command, argument, info ->
            if (info.separator == '=')
                throw new CommandLine.ParameterException(command.commandLine(), 'Diagnostic flags take no value')
            false // Resume ordinary parsing (including -vv clusters).
        } as CommandLine.IParameterPreprocessor
        root.addOption(OptionSpec.builder('-v', '--verbose').type(boolean[]).arity('0').preprocessor(noValue)
                .scopeType(CommandLine.ScopeType.INHERIT)
                .description('Increase detail: once DEBUG, twice or more TRACE; combines before/after the verb.',
                        semantic, 'Without -v/-q, SCHELM_VERBOSITY accepts: ' + enumTokens(DiagnosticLevel).join(', ')).build())
        root.addOption(OptionSpec.builder('-st', '--stacktrace').type(boolean[]).arity('0').preprocessor(noValue)
                .scopeType(CommandLine.ScopeType.INHERIT)
                .description('Show JVM technical details; credential-owned errors omit messages; automatic with DEBUG/TRACE.').build())
        root.addOption(OptionSpec.builder('-q', '--quiet').type(boolean[]).arity('0').preprocessor(noValue)
                .scopeType(CommandLine.ScopeType.INHERIT)
                .description('Use ERROR; conflicts with any -v/--verbose on the selected command path.').build())
    }

    Completed construct(CommandLine.ParseResult parsed, Map<String, String> env) {
        def selected = parsed.subcommand()
        if (selected == null) {
            selectRecognizedDiagnostics(parsed)
            throw new InputFailure('Select resolve, render, schemas or promote; use --help')
        }
        def alias = selected.commandSpec().name()
        Map body = [:]
        Map tool = [:]
        Map<String, String> sources = [:]
        fields(alternatives()[alias]).findAll { it.isAnnotationPresent(CliSyntax) }.each { field ->
            def syntax = field.getAnnotation(CliSyntax)
            if (syntax.position() >= 0 && selected.hasMatchedPositional(syntax.position())) {
                body[field.name] = selected.matchedPositionalValue(syntax.position(), null)
                sources[field.name] = 'argv'
            } else if (syntax.options().length && selected.hasMatchedOption(syntax.options().first())) {
                body[field.name] = selected.matchedOptionValue(syntax.options().first(), null)
                sources[field.name] = 'argv'
            }
        }
        // matchedOptions retains each occurrence (including -vv); never sum inherited stored values.
        // This fixed root/child path is enough for the actual commands, not a recursive group framework.
        def occurrences = [parsed, selected].collectMany { it.matchedOptions() }
        int verbose = occurrences.count { it.names().contains('--verbose') }
        boolean quiet = occurrences.any { it.names().contains('--quiet') }
        boolean explicitStacktrace = occurrences.any { it.names().contains('--stacktrace') }
        if (explicitStacktrace) levelSelected.call(token(DiagnosticDefaults.level()), true)
        if (quiet && verbose) throw new InputFailure('Cannot combine quiet and verbose')
        if (quiet || verbose) {
            tool.level = token(quiet ? DiagnosticLevel.ERROR : verbose == 1 ? DiagnosticLevel.DEBUG : DiagnosticLevel.TRACE)
            sources.level = 'argv'
        } else if (env.containsKey('SCHELM_VERBOSITY')) {
            // Do not even read an overridden fallback; it is never a competing CLI flag.
            def value = env.SCHELM_VERBOSITY
            if (!(value in enumTokens(DiagnosticLevel)))
                throw new InputFailure('Invalid SCHELM_VERBOSITY; expected error, info, debug or trace (lowercase)')
            tool.level = value
            sources.level = 'SCHELM_VERBOSITY'
        } else {
            sources.level = 'schema-default' // Omit the value: the semantic Schema owns INFO.
        }
        if (explicitStacktrace) { tool.stacktrace = true; sources.stacktrace = 'argv' }
        levelSelected.call(tool.containsKey('level') ? tool.level : token(DiagnosticDefaults.level()), explicitStacktrace)
        Invocation model = Invocation.Create.FromStruct([tool: tool, commands: [(alias): [selected: body]]], 'invocation')
        constructed.call(model)
        new Completed(model, sources.asImmutable())
    }

    static void checkCancellation() {
        if (Thread.currentThread().isInterrupted())
            throw new java.util.concurrent.CancellationException('Invocation interrupted')
    }

    void dispatch(Completed completed, PrintWriter out, PrintWriter err) {
        Operation selected = completed.model.commands.values().first()
        checkCancellation()
        def handler = handlers.call(selected)
        if (handler == null) throw new IllegalStateException('No explicitly bound handler')
        def level = selected.invocation.tool.level
        handler.execute(selected, new Context(level, out, err, selected.invocation.tool.stacktrace))
    }

    private void selectRecognizedDiagnostics(CommandLine.ParseResult parsed) {
        if (parsed == null) return
        def matches = [parsed, parsed.subcommand()].findAll().collectMany { it.matchedOptions() }
        int verbose = matches.count { it.names().contains('--verbose') }
        boolean quiet = matches.any { it.names().contains('--quiet') }
        def level = verbose && !quiet ? (verbose == 1 ? DiagnosticLevel.DEBUG : DiagnosticLevel.TRACE)
                : quiet && !verbose ? DiagnosticLevel.ERROR : DiagnosticDefaults.level()
        levelSelected.call(token(level), matches.any { it.names().contains('--stacktrace') })
    }

    int run(String[] argv, Map<String, String> env, PrintWriter out, PrintWriter err) {
        def cli = grammar(out, err) // Fresh parse graph on every invocation.
        CommandLine.ParseResult parsed
        try {
            parsed = cli.parseArgs(argv)
        } catch (CommandLine.ParameterException expected) {
            // Never echo parser messages/tokens: even an invalid argument might carry a secret.
            selectRecognizedDiagnostics(cli.parseResult)
            err.println('Invalid command arguments; use --help')
            failureReported.call(expected)
            err.flush()
            return ExitStatus.USAGE.code()
        }
        if (CommandLine.printHelpIfRequested(parsed)) return ExitStatus.SUCCESS.code()
        checkCancellation()
        Completed completed
        try {
            completed = construct(parsed, env)
        } catch (InputFailure expected) {
            err.println(expected.message)
            failureReported.call(expected)
            err.flush()
            return ExitStatus.USAGE.code()
        } catch (KlumValidationException expected) {
            // Semantic invocation constraints are configuration failures, separate from syntax.
            def admitted = fields(alternatives()[parsed.subcommand().commandSpec().name()])*.name as Set
            def members = expected.validationResults.collectMany { it.issues }.collect { it.member }.findAll { it in admitted }.unique()
            err.println(members ? 'Invalid invocation configuration; check constraints for: ' + members.join(', ')
                    : 'Invalid invocation configuration; check checkout, environment and output selection')
            failureReported.call(expected)
            err.flush()
            return ExitStatus.CONFIGURATION.code()
        }
        // Handler/internal/retrieval failures are not relabelled as usage or Model-input errors.
        dispatch(completed, out, err)
        out.flush()
        err.flush()
        ExitStatus.SUCCESS.code()
    }
}
