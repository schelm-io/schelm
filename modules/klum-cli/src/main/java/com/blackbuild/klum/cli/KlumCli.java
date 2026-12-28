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
import java.util.Collections;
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

    /** A validated invocation, with its typed selected request and input provenance. */
    public record Completed<R, C>(R model, C selected, Map<String, String> sources) {}

    /** An input rejection with a message suitable for diagnostic output. */
    public static final class InputFailure extends RuntimeException {
        public InputFailure(String message) { super(message); }

        private InputFailure(String message, KlumModelException cause) { super(message, cause); }
    }

    /** A host action using caller-owned streams. */
    @FunctionalInterface
    public interface Handler {
        void execute(PrintWriter out, PrintWriter err) throws Exception;
    }

    private final String name;
    private final String version;
    private final Class<R> root;
    private final Map<String, Class<? extends C>> commands;
    private final Function<Map<String, Object>, R> fromStruct;
    private final Function<R, Map<String, C>> requests;
    private final Function<R, List<?>> sharedScopes;

    /**
     * Registers command aliases as named children of the root Struct. Pass the
     * generated root factory and accessors for the built requests and shared scopes.
     * Each shared scope is verified with the selected command before dispatch.
     */
    public KlumCli(String name, String version, Class<R> root, Map<String, Class<? extends C>> commands,
                   Function<Map<String, Object>, R> fromStruct, Function<R, Map<String, C>> requests,
                   Function<R, List<?>> sharedScopes) {
        this.name = Objects.requireNonNull(name);
        this.version = Objects.requireNonNull(version);
        this.root = Objects.requireNonNull(root);
        this.commands = Collections.unmodifiableMap(new LinkedHashMap<>(commands));
        this.fromStruct = Objects.requireNonNull(fromStruct);
        this.requests = Objects.requireNonNull(requests);
        this.sharedScopes = Objects.requireNonNull(sharedScopes);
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
        return grammar(name, version, root, commands, out, err, configureRoot, decodeMapping);
    }

    static CommandLine grammar(String name, String version, Class<?> rootSchema,
                               Map<String, ? extends Class<?>> commands, PrintWriter out, PrintWriter err,
                               Consumer<CommandSpec> configureRoot, Function<String, Map<String, Object>> decodeMapping) {
        var policy = CliInputs.Policy.DEFAULT.at(rootSchema);
        var shared = CliInputs.discover(rootSchema, policy, "");
        var root = node(name, version, shared);
        shared.register(root, true, decodeMapping);
        configureRoot.accept(root);
        commands.forEach((alias, concrete) -> {
            var inputs = CliInputs.discover(concrete, policy.at(concrete), "/" + alias);
            var child = node(alias, version, inputs);
            // Attach inherited options before checking the local scope for collisions.
            root.addSubcommand(alias, child);
            child.usageMessage().footer(root.usageMessage().footer());
            inputs.register(child, false, decodeMapping);
            String description = CliInputs.summary(concrete);
            if (!description.isEmpty()) child.usageMessage().description(description);
        });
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
        return Optional.of(construct(parsed, config.get(), customize));
    }

    /** Prepares an invocation from argv without a caller-supplied configuration mapping. */
    public Optional<Completed<R, C>> prepare(String[] argv, PrintWriter out, PrintWriter err) {
        return prepare(grammar(out, err), argv, Map::of, input -> {});
    }

    /** Composes a parsed command path with explicit config and completes the root Model once. */
    public Completed<R, C> construct(CommandLine.ParseResult parsed, Map<String, ?> config, Consumer<Bound> customize) {
        var selected = parsed.subcommand();
        if (selected == null) throw new InputFailure("Select a command; use --help");
        String alias = selected.commandSpec().name();
        Map<String, String> sources = new LinkedHashMap<>();
        var body = inputs(selected.commandSpec()).bind(selected, CliInputs.mapping(config, alias), sources);
        var tree = inputs(parsed.commandSpec()).bind(parsed, config, sources);
        tree.put(alias, body);
        commands.forEach((name, type) -> {
            if (!name.equals(alias) && config.containsKey(name)) {
                var policy = CliInputs.Policy.DEFAULT.at(root).at(type);
                CliInputs.discover(type, policy, "/" + name).admitConfig(CliInputs.mapping(config, name));
            }
        });
        customize.accept(new Bound(parsed, tree, sources));
        return complete(alias, tree, sources);
    }

    private Completed<R, C> complete(String command, Map<String, Object> input, Map<String, String> sources) {
        if (!commands.containsKey(command)) throw new IllegalArgumentException("Unknown registered command " + command);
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

        var builtRequests = requests.apply(model);
        C selected = Objects.requireNonNull(builtRequests.get(command), "Missing completed command " + command);
        var failLevel = KlumSchemaSupport.getKlumValidation().getFailLevel();
        verifySelected(model, selected, failLevel);
        builtRequests.forEach((name, request) -> {
            if (request != selected && input.get(name) instanceof Map<?, ?> supplied && !supplied.isEmpty()) {
                verifySuppliedDormantFields(name, request, supplied, failLevel);
            }
        });
        return new Completed<>(model, selected, Map.copyOf(sources));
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
        sharedScopes.apply(model).forEach(scope -> KlumObjectSupport.of(scope).getValidation().verify(failLevel));
        KlumObjectSupport.of(selected).getValidation().verify(failLevel);
    }

    private void verifySuppliedDormantFields(String name, C request, Map<?, ?> supplied, Validate.Level failLevel) {
        var policy = CliInputs.Policy.DEFAULT.at(root).at(request.getClass());
        CliInputs.discover(request.getClass(), policy, "/" + name).verifySupplied(request, supplied, failLevel);
    }

    /** Checks cooperative cancellation without clearing the thread interrupt flag. */
    public static void checkCancellation() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("Invocation interrupted");
    }

    /** Allocates and calls the host's handler only after preparation succeeded. */
    public void dispatch(Completed<R, C> completed, PrintWriter out, PrintWriter err,
                         Function<C, Handler> handlers) throws Exception {
        checkCancellation();
        var handler = handlers.apply(completed.selected());
        if (handler == null) throw new IllegalStateException("No explicitly bound handler");
        handler.execute(out, err);
        out.flush();
        err.flush();
    }
}
