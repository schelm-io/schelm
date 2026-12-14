// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import com.blackbuild.annodocimal.annotations.AnnoDoc;
import com.blackbuild.klum.ast.Field;
import com.blackbuild.klum.ast.Struct;
import com.blackbuild.klum.ast.runtime.validation.KlumValidationException;
import groovy.lang.Closure;
import io.schelm.cli.ExitStatus;
import picocli.CommandLine;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Model.OptionSpec;
import picocli.CommandLine.Model.PositionalParamSpec;

import java.io.PrintWriter;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Builds a fresh picocli grammar for each call and constructs one validated
 * invocation from matched input. Help and version bypass Model construction and
 * the handler factory.
 */
public final class InvocationCli {
    /** Selected operation with its request and service dependencies already bound. */
    @FunctionalInterface
    public interface Handler {
        void execute(Context context) throws Exception;
    }

    /**
     * Effective diagnostics and caller-owned streams for a selected command.
     * @param level selected diagnostic level
     * @param out command output
     * @param err diagnostic output
     * @param stacktrace whether to include technical exception details
     */
    public record Context(DiagnosticLevel level, PrintWriter out, PrintWriter err, boolean stacktrace) {}

    /** Completed Model and named input sources for the adapter's construction boundary. */
    record Completed(Invocation model, Map<String, String> sources) {}

    private static final class InputFailure extends RuntimeException {
        InputFailure(String message) { super(message); }
    }

    private final Function<Operation, Handler> handlers;
    private final Consumer<Invocation> constructed;
    private final BiConsumer<DiagnosticLevel, Boolean> levelSelected;
    private final Consumer<Exception> failureReported;

    public InvocationCli(Function<Operation, Handler> handlers) {
        this(handlers, model -> {});
    }

    public InvocationCli(Function<Operation, Handler> handlers, Consumer<Invocation> constructed) {
        this(handlers, constructed, (level, requested) -> {}, failure -> {});
    }

    public InvocationCli(Function<Operation, Handler> handlers, Consumer<Invocation> constructed,
                         BiConsumer<DiagnosticLevel, Boolean> levelSelected, Consumer<Exception> failureReported) {
        this.handlers = handlers;
        this.constructed = constructed;
        this.levelSelected = levelSelected;
        this.failureReported = failureReported;
    }

    static Map<String, Class<? extends Operation>> alternatives() {
        try {
            var rule = Invocation.class.getDeclaredField("commands").getAnnotation(Field.class);
            var alternatives = (Closure<?>) rule.alternatives().getConstructor(Object.class, Object.class).newInstance(null, null);
            Object result = alternatives.call();
            if (!(result instanceof Map<?, ?> entries)) {
                throw new IllegalStateException("Expected command alternatives from the invocation Schema");
            }
            Map<String, Class<? extends Operation>> commands = new LinkedHashMap<>();
            entries.forEach((name, type) -> commands.put(String.class.cast(name), ((Class<?>) type).asSubclass(Operation.class)));
            return commands;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot read invocation Schema alternatives", failure);
        }
    }

    /** Returns the authored instance fields in superclass-first order. */
    static List<java.lang.reflect.Field> fields(Class<?> type) {
        if (type == Object.class) return List.of();
        var result = new ArrayList<>(fields(type.getSuperclass()));
        Arrays.stream(type.getDeclaredFields())
                .filter(field -> !field.isSynthetic() && !Modifier.isStatic(field.getModifiers()))
                .forEach(result::add);
        return result;
    }

    private static String documentation(AnnotatedElement element) {
        AnnoDoc doc = element.getAnnotation(AnnoDoc.class);
        return doc == null ? "" : doc.value().lines().findFirst().orElse("");
    }

    static String token(Enum<?> value) {
        try {
            var name = value.getDeclaringClass().getField(value.name()).getAnnotation(Struct.Name.class);
            return name == null ? value.name() : name.value();
        } catch (NoSuchFieldException failure) {
            throw new IllegalStateException("Cannot read invocation enum token", failure);
        }
    }

    private static final Map<String, DiagnosticLevel> LEVEL_TOKENS = levelTokens();

    private static Map<String, DiagnosticLevel> levelTokens() {
        Map<String, DiagnosticLevel> tokens = new LinkedHashMap<>();
        for (var level : DiagnosticLevel.values()) tokens.put(token(level), level);
        return tokens;
    }

    private static CommandSpec node(String name) {
        var version = InvocationCli.class.getPackage().getImplementationVersion();
        var spec = CommandSpec.create().name(name).mixinStandardHelpOptions(true)
                .version("schelm " + Objects.requireNonNullElse(version, "development"));
        spec.usageMessage().width(100)
                .footer("Exit status API: https://github.com/schelm-io/schelm/blob/main/docs/reference/exit-status.md");
        return spec;
    }

    static CommandLine grammar(PrintWriter out, PrintWriter err) {
        var root = node("schelm");
        fields(Invocation.class).stream().filter(field -> field.isAnnotationPresent(CliScope.class))
                .forEach(scope -> addParameters(root, scope.getType(), true));
        addDiagnosticOptions(root);
        alternatives().forEach((alias, concrete) -> {
            var child = node(alias);
            String description = documentation(concrete);
            if (!description.isEmpty()) child.usageMessage().description(description);
            addParameters(child, concrete, false);
            root.addSubcommand(alias, child);
        });
        var cli = new CommandLine(root).setOut(out).setErr(err).setExpandAtFiles(false);
        cli.setColorScheme(CommandLine.Help.defaultColorScheme(CommandLine.Help.Ansi.OFF));
        return cli;
    }

    private static void addParameters(CommandSpec spec, Class<?> schema, boolean inherited) {
        for (var field : fields(schema)) {
            var syntax = field.getAnnotation(CliSyntax.class);
            if (syntax == null) continue;
            boolean required = field.isAnnotationPresent(Struct.Required.class);
            String label = "<" + field.getName() + ">";
            String description = documentation(field);
            if (syntax.position() >= 0) {
                spec.addPositional(PositionalParamSpec.builder().index(Integer.toString(syntax.position()))
                        .arity("1").type(String.class).required(required).paramLabel(label).description(description).build());
            } else {
                var option = OptionSpec.builder(syntax.options()).arity("1").type(String.class)
                        .required(required).description(description).paramLabel(label);
                if (inherited) option.scopeType(CommandLine.ScopeType.INHERIT);
                spec.addOption(option.build());
            }
        }
    }

    private static void addDiagnosticOptions(CommandSpec root) {
        String semantic;
        try {
            semantic = documentation(ToolScope.class.getDeclaredField("level"))
                    + " Semantic default: " + token(ToolScope.DEFAULT_LEVEL) + ".";
        } catch (NoSuchFieldException failure) {
            throw new IllegalStateException("Cannot read diagnostic level documentation", failure);
        }
        // Picocli admits attached assignments even with arity 0.
        CommandLine.IParameterPreprocessor noValue = (args, command, argument, info) -> {
            if ("=".equals(info.get("separator"))) {
                throw new CommandLine.ParameterException(command.commandLine(), "Diagnostic flags take no value");
            }
            return false; // Resume ordinary parsing, including -vv clusters.
        };
        root.addOption(OptionSpec.builder("-v", "--verbose").type(boolean[].class).arity("0").preprocessor(noValue)
                .scopeType(CommandLine.ScopeType.INHERIT)
                .description("Increase detail: once DEBUG, twice or more TRACE; combines before/after the verb.",
                        semantic, "Without -v/-q, SCHELM_VERBOSITY accepts: " + String.join(", ", LEVEL_TOKENS.keySet())).build());
        root.addOption(OptionSpec.builder("-st", "--stacktrace").type(boolean[].class).arity("0").preprocessor(noValue)
                .scopeType(CommandLine.ScopeType.INHERIT)
                .description("Show JVM technical details; credential-owned errors omit messages; automatic with DEBUG/TRACE.").build());
        root.addOption(OptionSpec.builder("-q", "--quiet").type(boolean[].class).arity("0").preprocessor(noValue)
                .scopeType(CommandLine.ScopeType.INHERIT)
                .description("Use ERROR; conflicts with any -v/--verbose on the selected command path.").build());
    }

    private record DiagnosticFlags(long verbose, boolean quiet, boolean requested) {
        static DiagnosticFlags matched(CommandLine.ParseResult parsed) {
            // Keep each occurrence, including -vv. Stored values of inherited options can overlap.
            var matches = new ArrayList<>(parsed.matchedOptions());
            if (parsed.subcommand() != null) matches.addAll(parsed.subcommand().matchedOptions());
            return new DiagnosticFlags(matches.stream().filter(option -> Arrays.asList(option.names()).contains("--verbose")).count(),
                    matches.stream().anyMatch(option -> Arrays.asList(option.names()).contains("--quiet")),
                    matches.stream().anyMatch(option -> Arrays.asList(option.names()).contains("--stacktrace")));
        }

        boolean conflicting() {
            return quiet && verbose > 0;
        }

        DiagnosticLevel level() {
            if (conflicting()) return ToolScope.DEFAULT_LEVEL;
            if (quiet) return DiagnosticLevel.ERROR;
            if (verbose == 1) return DiagnosticLevel.DEBUG;
            if (verbose > 1) return DiagnosticLevel.TRACE;
            return ToolScope.DEFAULT_LEVEL;
        }
    }

    Completed construct(CommandLine.ParseResult parsed, Map<String, String> env) {
        var selected = parsed.subcommand();
        if (selected == null) {
            selectRecognizedDiagnostics(parsed);
            throw new InputFailure("Select resolve, render, schemas or promote; use --help");
        }
        String alias = selected.commandSpec().name();
        Map<String, String> body = new LinkedHashMap<>();
        Map<String, Object> tool = new LinkedHashMap<>();
        Map<String, String> sources = new LinkedHashMap<>();
        for (var field : fields(alternatives().get(alias))) {
            var syntax = field.getAnnotation(CliSyntax.class);
            if (syntax == null) continue;
            if (syntax.position() >= 0 && selected.hasMatchedPositional(syntax.position())) {
                body.put(field.getName(), selected.matchedPositionalValue(syntax.position(), null));
                sources.put(field.getName(), "argv");
            } else if (syntax.options().length > 0 && selected.hasMatchedOption(syntax.options()[0])) {
                body.put(field.getName(), selected.matchedOptionValue(syntax.options()[0], null));
                sources.put(field.getName(), "argv");
            }
        }

        var flags = DiagnosticFlags.matched(parsed);
        if (flags.requested()) levelSelected.accept(ToolScope.DEFAULT_LEVEL, true);
        if (flags.conflicting()) throw new InputFailure("Cannot combine quiet and verbose");

        DiagnosticLevel level = flags.level();
        if (flags.quiet() || flags.verbose() > 0) {
            tool.put("level", token(level));
            sources.put("level", "argv");
        } else if (env.containsKey("SCHELM_VERBOSITY")) {
            // Do not read an overridden fallback.
            String value = env.get("SCHELM_VERBOSITY");
            level = LEVEL_TOKENS.get(value);
            if (level == null) {
                throw new InputFailure("Invalid SCHELM_VERBOSITY; expected error, info, debug or trace (lowercase)");
            }
            tool.put("level", value);
            sources.put("level", "SCHELM_VERBOSITY");
        } else {
            sources.put("level", "schema-default");
        }

        if (flags.requested()) {
            tool.put("stacktrace", true);
            sources.put("stacktrace", "argv");
        }
        levelSelected.accept(level, flags.requested());
        Invocation model = Invocation.Create.FromStruct(Map.of("tool", tool, "commands", Map.of(alias, Map.of("selected", body))), "invocation");
        constructed.accept(model);
        return new Completed(model, Map.copyOf(sources));
    }

    /** Checks cooperative cancellation without clearing the thread interrupt flag. */
    public static void checkCancellation() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("Invocation interrupted");
    }

    void dispatch(Completed completed, PrintWriter out, PrintWriter err) throws Exception {
        Operation selected = completed.model().getCommands().values().iterator().next();
        checkCancellation();
        Handler handler = handlers.apply(selected);
        if (handler == null) throw new IllegalStateException("No explicitly bound handler");
        var scope = selected.getInvocation().getTool();
        handler.execute(new Context(scope.getLevel(), out, err, scope.showStacktraces()));
    }

    private void selectRecognizedDiagnostics(CommandLine.ParseResult parsed) {
        if (parsed == null) return;
        var flags = DiagnosticFlags.matched(parsed);
        levelSelected.accept(flags.level(), flags.requested());
    }

    /**
     * Parses argv and, after successful validation, executes the selected handler.
     * Handler failures propagate to the caller's diagnostic boundary.
     * @param argv arguments after the executable name
     * @param env caller-supplied environment
     * @param out stream for command output and help
     * @param err stream for diagnostics
     * @return the exit code for success or a reported input failure
     * @throws Exception if a handler or host callback fails
     */
    public int run(String[] argv, Map<String, String> env, PrintWriter out, PrintWriter err) throws Exception {
        var cli = grammar(out, err);
        CommandLine.ParseResult parsed;
        try {
            parsed = cli.parseArgs(argv);
        } catch (CommandLine.ParameterException expected) {
            // Parser messages and tokens may contain input the caller should keep private.
            selectRecognizedDiagnostics(cli.getParseResult());
            return report("Invalid command arguments; use --help", expected, err, ExitStatus.USAGE);
        }
        if (CommandLine.printHelpIfRequested(parsed)) return ExitStatus.SUCCESS.code();

        checkCancellation();
        Completed completed;
        try {
            completed = construct(parsed, env);
        } catch (InputFailure expected) {
            return report(expected.getMessage(), expected, err, ExitStatus.USAGE);
        } catch (KlumValidationException expected) {
            var admitted = fields(alternatives().get(parsed.subcommand().commandSpec().name())).stream()
                    .map(java.lang.reflect.Field::getName).toList();
            var members = expected.getValidationResults().stream().flatMap(result -> result.getIssues().stream())
                    .map(issue -> issue.getMember()).filter(admitted::contains).distinct().toList();
            String message = members.isEmpty()
                    ? "Invalid invocation configuration; check checkout, environment and output selection"
                    : "Invalid invocation configuration; check constraints for: " + String.join(", ", members);
            return report(message, expected, err, ExitStatus.CONFIGURATION);
        }

        dispatch(completed, out, err);
        out.flush();
        err.flush();
        return ExitStatus.SUCCESS.code();
    }

    private int report(String message, Exception failure, PrintWriter err, ExitStatus status) {
        err.println(message);
        failureReported.accept(failure);
        err.flush();
        return status.code();
    }
}
