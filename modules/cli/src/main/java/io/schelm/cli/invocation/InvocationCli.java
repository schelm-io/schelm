// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import com.blackbuild.klum.ast.Struct;
import com.blackbuild.klum.ast.runtime.validation.KlumValidationException;
import com.blackbuild.klum.cli.KlumCli;
import com.blackbuild.klum.cli.KlumCli.InputFailure;
import io.schelm.api.ModelFileLoader;
import io.schelm.cli.ExitStatus;
import io.schelm.cli.SchelmCli;
import picocli.CommandLine;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Model.OptionSpec;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/** Binds ScHelm commands and diagnostic policy to the KlumCLI invocation lifecycle. */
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

    private static final String VERSION = "schelm "
            + Objects.requireNonNullElse(SchelmCli.class.getPackage().getImplementationVersion(), "development");
    static final KlumCli<Invocation, Operation> CORE = new KlumCli<>("schelm", VERSION, Invocation.class,
            commandTypes(), tree -> Invocation.Create.FromStruct(tree, "invocation"),
            Invocation::getCommands, model -> List.of(model.getTool()));

    static Map<String, Class<? extends Operation>> commandTypes() {
        // The same concrete Operation declarations supply the Model Cluster.
        Map<String, Class<? extends Operation>> commands = new LinkedHashMap<>();
        for (var field : Invocation.class.getDeclaredFields()) {
            if (Operation.class.isAssignableFrom(field.getType())) {
                commands.put(field.getName(), field.getType().asSubclass(Operation.class));
            }
        }
        return Collections.unmodifiableMap(commands);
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

    static CommandLine grammar(PrintWriter out, PrintWriter err) {
        return CORE.grammar(out, err, root -> {
            root.usageMessage().footer(
                    "Exit status API: https://github.com/schelm-io/schelm/blob/main/docs/reference/exit-status.md");
            addDiagnosticOptions(root);
        }, text -> ModelFileLoader.readYaml(text, "argv"));
    }

    private static void addDiagnosticOptions(CommandSpec root) {
        String semantic = String.join(" ", KlumCli.sharedHelp(root, "tool", "level"))
                + " Semantic default: " + token(ToolScope.DEFAULT_LEVEL) + ".";
        // Picocli admits attached assignments even with arity 0.
        CommandLine.IParameterPreprocessor noValue = (args, command, argument, info) -> {
            if ("=".equals(info.get("separator"))) {
                throw new CommandLine.ParameterException(command.commandLine(), "Diagnostic flags take no value");
            }
            return false; // Resume ordinary parsing, including -vv clusters.
        };
        KlumCli.addSharedOption(root, "tool", "level", OptionSpec.builder("-v", "--verbose").type(boolean[].class).arity("0").preprocessor(noValue)
                .description("Increase detail: once DEBUG, twice or more TRACE; combines before/after the verb.",
                        semantic, "Without -v/-q, SCHELM_VERBOSITY accepts: " + String.join(", ", LEVEL_TOKENS.keySet())));
        KlumCli.addSharedOption(root, "tool", "stacktrace", OptionSpec.builder("-st", "--stacktrace").type(boolean[].class).arity("0").preprocessor(noValue)
                .description("Show JVM technical details; credential-owned errors omit messages; automatic with DEBUG/TRACE."));
        KlumCli.addSharedOption(root, "tool", "level", OptionSpec.builder("-q", "--quiet").type(boolean[].class).arity("0").preprocessor(noValue)
                .description("Use ERROR; conflicts with any -v/--verbose on the selected command path."));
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

    void applyDiagnostics(KlumCli.Bound bound, Map<String, String> env) {
        var tool = new LinkedHashMap<String, Object>();
        var sources = bound.sources();
        var flags = DiagnosticFlags.matched(bound.parsing());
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
        bound.input().put("tool", tool);
    }

    void dispatch(KlumCli.Completed<Invocation, Operation> completed, PrintWriter out, PrintWriter err) throws Exception {
        CORE.dispatch(completed, out, err, selected -> {
            var handler = handlers.apply(selected);
            if (handler == null) return null;
            var scope = selected.getInvocation().getTool();
            return (output, diagnostic) -> handler.execute(new Context(
                    scope.getLevel(), output, diagnostic, scope.showStacktraces()));
        });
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
        KlumCli.Completed<Invocation, Operation> completed;
        try {
            var result = CORE.prepare(cli, argv, Map::of, bound -> applyDiagnostics(bound, env));
            if (result.isEmpty()) return ExitStatus.SUCCESS.code();
            completed = result.get();
        } catch (CommandLine.ParameterException expected) {
            // Parser messages and tokens may contain input the caller should keep private.
            selectRecognizedDiagnostics(cli.getParseResult());
            return report("Invalid command arguments; use --help", expected, err, ExitStatus.USAGE);
        } catch (InputFailure expected) {
            if (cli.getParseResult().subcommand() == null) {
                selectRecognizedDiagnostics(cli.getParseResult());
                return report("Select resolve, render, schemas, promote or ops; use --help", expected, err, ExitStatus.USAGE);
            }
            return report(expected.getMessage(), expected, err, ExitStatus.USAGE);
        } catch (KlumValidationException expected) {
            var admitted = KlumCli.admittedMembers(cli.getParseResult());
            var members = expected.getValidationResults().stream().flatMap(result -> result.getIssues().stream())
                    .map(issue -> issue.getMember()).filter(admitted::contains).distinct().toList();
            String message = members.isEmpty()
                    ? "Invalid invocation configuration; check checkout, environment and output selection"
                    : "Invalid invocation configuration; check constraints for: " + String.join(", ", members);
            return report(message, expected, err, ExitStatus.CONFIGURATION);
        }

        constructed.accept(completed.model());
        dispatch(completed, out, err);
        return ExitStatus.SUCCESS.code();
    }

    private int report(String message, Exception failure, PrintWriter err, ExitStatus status) {
        err.println(message);
        failureReported.accept(failure);
        err.flush();
        return status.code();
    }
}
