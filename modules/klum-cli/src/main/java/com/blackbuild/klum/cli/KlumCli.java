// SPDX-License-Identifier: Apache-2.0
package com.blackbuild.klum.cli;

import com.blackbuild.klum.ast.Validate;
import com.blackbuild.klum.ast.runtime.KlumConstruction;
import com.blackbuild.klum.ast.runtime.KlumModelException;
import com.blackbuild.klum.ast.runtime.KlumObjectSupport;
import com.blackbuild.klum.ast.runtime.KlumSchemaSupport;
import com.blackbuild.klum.ast.runtime.validation.KlumValidationResult;
import picocli.CommandLine;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Model.OptionSpec;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static picocli.CommandLine.Model.UsageMessageSpec.SECTION_KEY_OPTION_LIST;

/**
 * Builds a fresh picocli command tree from compiled KlumAST Schemas and
 * constructs a validated request for the selected command.
 * @param <R> root Schema type
 * @param <C> common command request type
 */
public final class KlumCli<R, C> {
    /** Inputs and their provenance for one selected command, before construction. */
    public record Bound(CommandLine.ParseResult parsing, Map<String, Object> input, Map<String, String> sources) {}

    /** A validated invocation with the canonical Struct name, selected request and provenance by Struct pointer. */
    public record Completed<R, C>(R model, String command, C selected, Map<String, String> sources) {}

    /** An input rejection with a message suitable for diagnostic output. */
    public static final class InputFailure extends RuntimeException {
        public InputFailure(String message) { super(message); }

        private InputFailure(String message, KlumModelException cause) { super(message, cause); }
    }

    /** A host action using caller-owned streams and returning a host-defined result. */
    @FunctionalInterface
    public interface Handler {
        int execute(PrintWriter out, PrintWriter err) throws Exception;
    }

    private final String name;
    private final String version;
    private final Class<C> requestType;
    private final CliInputs shared;
    private final Map<String, CliInputs.Command> commands = new LinkedHashMap<>();
    private final Function<Map<String, Object>, R> fromStruct;

    /**
     * Discovers commands and shared scopes on the invocation Schema. The
     * factory constructs the root from the canonical Struct map.
     */
    public static <R, C> KlumCli<R, C> forSchema(String name, String version, Class<R> root, Class<C> requestType,
                                               Function<Map<String, Object>, R> fromStruct) {
        return new KlumCli<>(name, version, root, requestType, fromStruct);
    }

    private KlumCli(String name, String version, Class<R> root, Class<C> requestType,
                    Function<Map<String, Object>, R> fromStruct) {
        this.name = Objects.requireNonNull(name);
        this.version = Objects.requireNonNull(version);
        this.requestType = Objects.requireNonNull(requestType);
        this.fromStruct = Objects.requireNonNull(fromStruct);
        shared = CliInputs.root(Objects.requireNonNull(root), requestType);
        shared.commands().forEach(command -> commands.put(command.name(), command));
    }

    /** Builds a fresh parser for an invocation or for help and completion. */
    public CommandLine grammar(PrintWriter out, PrintWriter err) {
        return grammar(out, err, spec -> {}, KlumCli::unconfiguredMapping);
    }

    /**
     * Builds a parser with additional host-owned root options and an explicit
     * mapping decoder for typed virtual setters. The decoder returns a Struct
     * map or throws IllegalArgumentException.
     */
    public CommandLine grammar(PrintWriter out, PrintWriter err, Consumer<CommandSpec> configureRoot,
                               Function<String, Map<String, Object>> decodeMapping) {
        var root = node(name, version, shared);
        shared.register(root, true, decodeMapping);
        configureRoot.accept(root);
        if (root.subcommandsCaseInsensitive()) shared.checkCommandNames(true);
        for (var command : commands.values()) {
            var child = node(command.name(), version, command.inputs())
                    .aliases(command.aliases().toArray(String[]::new))
                    .optionsCaseInsensitive(root.optionsCaseInsensitive());
            // Attach inherited options before checking the local scope for collisions.
            root.addSubcommand(command.name(), child);
            child.usageMessage().footer(root.usageMessage().footer());
            command.inputs().register(child, false, decodeMapping);
            child.usageMessage().description(command.description().toArray(String[]::new));
        }
        var cli = new CommandLine(root).setOut(out).setErr(err).setExpandAtFiles(false);
        cli.setColorScheme(CommandLine.Help.defaultColorScheme(CommandLine.Help.Ansi.OFF));
        return cli;
    }

    private static CommandSpec node(String name, String version, CliInputs inputs) {
        var spec = CommandSpec.wrapWithoutInspection(inputs).name(name).mixinStandardHelpOptions(true).version(version);
        spec.usageMessage().width(100);
        spec.usageMessage().sectionMap().put(SECTION_KEY_OPTION_LIST, CliInputs::optionHelp);
        return spec;
    }

    private static Map<String, Object> unconfiguredMapping(String text) {
        throw new IllegalArgumentException("The host must supply a mapping decoder for this input");
    }

    static CliInputs inputs(CommandSpec command) {
        return (CliInputs) command.userObject();
    }

    /** Returns the help of an admitted shared input, including a hidden one. */
    public static List<String> sharedHelp(CommandSpec spec, String bundle, String member) {
        return inputs(spec).inBundle(bundle, member).help();
    }

    /** Adds a host-owned flag to the help section of an admitted shared input. */
    public static void addSharedOption(CommandSpec spec, String bundle, String member, OptionSpec.Builder option) {
        CliInputs.addOption(spec, option.userObject(inputs(spec).inBundle(bundle, member))
                .scopeType(CommandLine.ScopeType.INHERIT).build());
    }

    /** Lists the Schema member names admitted on the parsed command path. */
    public static List<String> admittedMembers(CommandLine.ParseResult parsed) {
        var members = new ArrayList<>(inputs(parsed.commandSpec()).members());
        if (parsed.subcommand() != null) members.addAll(inputs(parsed.subcommand().commandSpec()).members());
        return List.copyOf(members);
    }

    /**
     * Parses argv and prepares a validated invocation. Help and version are
     * written to the parser's output and return empty before loading config,
     * constructing a Model or allocating a handler.
     */
    public Optional<Completed<R, C>> prepare(CommandLine cli, String[] argv,
                                            Supplier<? extends Map<String, ?>> config, Consumer<Bound> customize) {
        var parsed = cli.parseArgs(argv);
        if (CommandLine.printHelpIfRequested(parsed)) return Optional.empty();
        checkCancellation();
        return Optional.of(construct(parsed, selectedCommand(parsed), config.get(), customize));
    }

    /** Prepares an invocation from argv without a caller-supplied configuration mapping. */
    public Optional<Completed<R, C>> prepare(String[] argv, PrintWriter out, PrintWriter err) {
        return prepare(grammar(out, err), argv, Map::of, input -> {});
    }

    /** Composes a parsed command path with explicit config and completes the root Model once. */
    public Completed<R, C> construct(CommandLine.ParseResult parsed, Map<String, ?> config, Consumer<Bound> customize) {
        return construct(parsed, selectedCommand(parsed), config, customize);
    }

    private Completed<R, C> construct(CommandLine.ParseResult parsed, CliInputs.Command command,
                                      Map<String, ?> config, Consumer<Bound> customize) {
        var commandName = command.name();
        Map<String, String> sources = new LinkedHashMap<>();
        for (var occurrence : commands.values()) {
            for (var alias : occurrence.aliases()) {
                if (config.containsKey(alias)) {
                    throw new InputFailure("Use the canonical config key '" + occurrence.name() + "' instead of alias '" + alias + "'");
                }
            }
            if (occurrence != command && config.containsKey(occurrence.name())) {
                occurrence.inputs().admitConfig(CliInputs.mapping(config, occurrence.name()));
            }
        }
        var body = command.inputs().bind(parsed.subcommand(), CliInputs.mapping(config, commandName), sources);
        var tree = shared.bind(parsed, config, sources);
        tree.put(commandName, body);
        customize.accept(new Bound(parsed, tree, sources));
        return complete(command, tree, sources);
    }

    private CliInputs.Command selectedCommand(CommandLine.ParseResult parsed) {
        var selected = parsed.subcommand();
        if (selected == null) throw new InputFailure("Select a command; use --help");
        var command = commands.get(selected.commandSpec().name());
        if (command == null) throw new IllegalArgumentException("Unknown registered command " + selected.commandSpec().name());
        return command;
    }

    private Completed<R, C> complete(CliInputs.Command command, Map<String, Object> input, Map<String, String> sources) {
        Map<String, Object> tree = new LinkedHashMap<>();
        commands.keySet().forEach(name -> tree.put(name, Map.of()));
        tree.putAll(input);
        R model;
        try {
            model = KlumConstruction.withoutAutomaticVerification(() -> fromStruct.apply(tree));
        } catch (KlumModelException failure) {
            var facts = failure.getStructuredInputFailure();
            if (facts == null) throw failure;
            throw switch (facts.getCategory()) {
                case UNADMITTED_INPUT -> {
                    String pointer = facts.getPointer();
                    // An unlocated rejection can be a defect in the factory's Schema declaration.
                    if (pointer == null || pointer.isEmpty()) yield failure;
                    // Parent path segments can be caller-supplied map entry keys.
                    yield new InputFailure("Unadmitted input" +
                            inputMember(pointer.substring(pointer.lastIndexOf('/') + 1)), failure);
                }
                case PAYLOAD_REJECTED -> new InputFailure("Invalid input value" +
                        inputMember(facts.getExternalName()), failure);
                case SELECTED_INVOCATION_FAILED -> failure;
            };
        }

        C selected = requestType.cast(Objects.requireNonNull(command.read(model), "Missing completed command " + command.name()));
        var failLevel = KlumSchemaSupport.getKlumValidation().getFailLevel();
        verifySelected(model, selected, failLevel);
        for (var dormant : commands.values()) {
            if (dormant != command && input.get(dormant.name()) instanceof Map<?, ?> supplied && !supplied.isEmpty()) {
                dormant.verifySupplied(model, supplied, failLevel);
            }
        }
        return new Completed<>(model, command.name(), selected, Map.copyOf(sources));
    }

    private static String inputMember(String name) {
        if (name == null || name.isEmpty()) return "";
        // An unknown member name comes from the caller. Keep the display bounded and single-line.
        int limit = 160;
        boolean truncated = name.length() > limit;
        if (truncated) name = name.substring(0, limit);
        return " for " + name.replaceAll("[^ -~]", "?") + (truncated ? "..." : "");
    }

    void verifySelected(R model, C selected, Validate.Level failLevel) {
        var result = KlumObjectSupport.of(model).getValidation().getResult();
        if (result != null) KlumValidationResult.throwOn(List.of(result), failLevel);
        shared.verifyShared(model, failLevel);
        KlumObjectSupport.of(selected).getValidation().verify(failLevel);
    }

    /** Checks cooperative cancellation without clearing the thread interrupt flag. */
    public static void checkCancellation() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("Invocation interrupted");
    }

    /** Allocates and calls the host's handler, flushes both writers and returns the handler result. */
    public int dispatch(Completed<R, C> completed, PrintWriter out, PrintWriter err,
                        Function<C, Handler> handlers) throws Exception {
        checkCancellation();
        var handler = handlers.apply(completed.selected());
        if (handler == null) throw new IllegalStateException("No explicitly bound handler");
        int result = handler.execute(out, err);
        out.flush();
        err.flush();
        return result;
    }
}
