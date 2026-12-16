// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import com.blackbuild.annodocimal.annotations.AnnoDoc;
import com.blackbuild.klum.ast.runtime.generated.GeneratedInput;
import io.schelm.api.ModelFileLoader;
import picocli.CommandLine;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Model.OptionSpec;
import picocli.CommandLine.Model.PositionalParamSpec;

import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import static io.schelm.cli.invocation.InvocationCli.InputFailure;

final class CliInputs {
    record Policy(boolean options, boolean shortAliases) {
        static final Policy DEFAULT = new Policy(true, false);

        Policy at(Class<?> schema) {
            var local = schema.getDeclaredAnnotation(CliPolicy.class);
            if (local == null) return this;
            return new Policy(resolve(local.options(), options), resolve(local.shortAliases(), shortAliases));
        }

        private static boolean resolve(CliSetting setting, boolean inherited) {
            return switch (setting) {
                case INHERIT -> inherited;
                case ENABLED -> true;
                case DISABLED -> false;
            };
        }
    }

    private record Bundle(String name, String heading, String description) {}

    record Binding(String member, String structuralName, String path, Class<?> type, AnnotatedElement declaration,
                   int position, List<String> options, List<String> help, boolean required, boolean cliOnly,
                   boolean virtual, Bundle bundle) {
        private CommandLine.ITypeConverter<?> converter() {
            if (virtual) return text -> {
                try {
                    return ModelFileLoader.readYaml(text, "argv");
                } catch (IllegalArgumentException invalid) {
                    throw new CommandLine.TypeConversionException("Expected a mapping for " + path);
                }
            };
            if (type == boolean.class || type == Boolean.class) return text -> switch (text) {
                case "true" -> true;
                case "false" -> false;
                default -> throw new CommandLine.TypeConversionException("Expected true or false for " + path);
            };
            // FromStruct applies the Schema's String and enum token rules.
            return text -> text;
        }

        String label() {
            return "<" + member + ">";
        }

        Object matched(CommandLine.ParseResult parsed) {
            // Call only after a match. Empty Strings and explicit false are supplied values.
            return position >= 0 ? parsed.matchedPositionalValue(position, null)
                    : parsed.matchedOptionValue(options.getFirst(), null);
        }

        boolean matches(CommandLine.ParseResult parsed) {
            return position >= 0 ? parsed.hasMatchedPositional(position)
                    : !options.isEmpty() && parsed.hasMatchedOption(options.getFirst());
        }
    }

    private final List<Binding> bindings = new ArrayList<>();

    static CliInputs discover(Class<?> schema, Policy policy, String path) {
        var result = new CliInputs();
        result.discover(schema, policy, path, null);
        return result;
    }

    private void discover(Class<?> schema, Policy policy, String path, Bundle bundle) {
        if (schema == Object.class) return;
        discover(schema.getSuperclass(), policy, path, bundle);
        // The compiled Builder identifies admitted members without instantiating the Model or its defaults.
        var builder = builder(schema);
        var schemaFact = builder.getDeclaredAnnotation(GeneratedInput.Schema.class);
        if (!"IDENTITY".equals(schemaFact.namingProfile())) {
            throw new IllegalStateException("CLI Schema requires identity Struct naming: " + schema.getName()
                    + "; use @Struct.Name for a structural override");
        }
        var declared = builder.getDeclaredMethods();
        var fields = Arrays.stream(declared)
                .filter(method -> method.isAnnotationPresent(GeneratedInput.Field.class))
                .collect(Collectors.toMap(method -> method.getAnnotation(GeneratedInput.Field.class).value(),
                        method -> method));
        for (var field : schema.getDeclaredFields()) {
            var accessor = fields.get(field.getName());
            var fact = accessor == null ? null : accessor.getAnnotation(GeneratedInput.Field.class);
            var scope = field.getAnnotation(CliScope.class);
            boolean admitted = fact != null && !fact.ignored() && fact.exclusion().isEmpty();
            if (scope != null) {
                if (!admitted || bundle != null) {
                    throw new IllegalStateException("@CliScope requires a direct owned bundle: " + field);
                }
                if (field.isAnnotationPresent(CliOnly.class)) {
                    throw new IllegalStateException("Declare @CliOnly on individual bundle inputs: " + field);
                }
                String name = structuralName(fact.value(), fact.rename());
                discover(field.getType(), policy, pointer(path, name), new Bundle(name, scope.value(), summary(field)));
            } else if (admitted && scalar(field.getType())) {
                add(policy, path, field.getName(), fact.rename(), field.getType(), field, fact.rawInputRequired(),
                        false, bundle);
            } else {
                if (field.isAnnotationPresent(CliOnly.class)) {
                    throw new IllegalStateException("@CliOnly requires an admitted CLI input: " + field);
                }
                var syntax = field.getAnnotation(CliSyntax.class);
                if (syntax != null && !syntax.hidden() && (syntax.options().length > 0 || syntax.position() >= 0)) {
                    throw new IllegalStateException("@CliSyntax requires an admitted String, boolean, Boolean or enum field: "
                            + field.toGenericString() + " at " + (path.isEmpty() ? "the root command" : path));
                }
            }
        }
        for (var method : declared) {
            var operation = method.getAnnotation(GeneratedInput.Operation.class);
            if (!method.isAnnotationPresent(GeneratedInput.VirtualScope.class) || operation.ignored()) {
                if (method.isAnnotationPresent(CliOnly.class)) {
                    throw new IllegalStateException("@CliOnly requires an admitted CLI input: " + method);
                }
                continue;
            }
            var parameter = (ParameterizedType) method.getGenericParameterTypes()[0];
            var type = (Class<?>) parameter.getActualTypeArguments()[0];
            add(policy, path, method.getName(), operation.rename(), type, method, false, true, bundle);
        }
    }

    static Class<?> builder(Class<?> schema) {
        try {
            return Class.forName(schema.getName() + "_DSL$Builder", false, schema.getClassLoader());
        } catch (ClassNotFoundException failure) {
            throw new IllegalStateException("Cannot read CLI Schema Builder for " + schema.getName(), failure);
        }
    }

    private static boolean scalar(Class<?> type) {
        return type == String.class || type == boolean.class || type == Boolean.class || type.isEnum();
    }

    private static String structuralName(String member, String rename) {
        return rename.isEmpty() ? member : rename;
    }

    private static String pointer(String path, String name) {
        return path + "/" + name.replace("~", "~0").replace("/", "~1");
    }

    private void add(Policy policy, String parent, String member, String rename, Class<?> type,
                     AnnotatedElement declaration, boolean required, boolean virtual, Bundle bundle) {
        var syntax = declaration.getAnnotation(CliSyntax.class);
        int position = syntax == null ? -1 : syntax.position();
        List<String> options = List.of();
        if (syntax == null || !syntax.hidden()) {
            if (syntax != null && syntax.options().length > 0) {
                options = List.of(syntax.options());
            } else if (position < 0 && policy.options()) {
                options = policy.shortAliases() && (syntax == null || !syntax.noShortAlias())
                        ? List.of("-" + member.charAt(0), "--" + member) : List.of("--" + member);
            }
        } else {
            position = -1;
        }

        if (position >= 0 && (!options.isEmpty() || bundle != null)) {
            throw new IllegalStateException("Invalid positional declaration " + declaration
                    + ": include a positional only on the command and give it no aliases");
        }
        String name = structuralName(member, rename);
        var binding = new Binding(member, name, pointer(parent, name), type, declaration, position, options,
                help(declaration, virtual), required, declaration.isAnnotationPresent(CliOnly.class), virtual, bundle);
        for (var existing : bindings) {
            if (binding.path().equals(existing.path()) || (member.equals(existing.member())
                    && Objects.equals(bundle, existing.bundle()))) {
                throw new IllegalStateException("Duplicate CLI input " + binding.path() + ": "
                        + existing.declaration() + " and " + declaration);
            }
        }
        bindings.add(binding);
    }

    static String summary(AnnotatedElement element) {
        return help(element, false).stream().findFirst().orElse("");
    }

    private static List<String> help(AnnotatedElement element, boolean virtual) {
        var override = element.getAnnotation(CliHelp.class);
        if (override != null) return override.value().lines().toList();
        var doc = element.getAnnotation(AnnoDoc.class);
        if (doc == null) return List.of();

        var lines = doc.value().lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
        var result = new ArrayList<String>();
        lines.stream().filter(line -> !line.startsWith("@")).findFirst().map(CliInputs::terminal).ifPresent(result::add);
        if (virtual) {
            lines.stream().filter(line -> line.startsWith("@param ")).findFirst()
                    .map(line -> line.split("\\s+", 3)).filter(parts -> parts.length == 3)
                    .map(parts -> terminal(parts[2])).ifPresent(result::add);
        }
        return List.copyOf(result);
    }

    private static String terminal(String line) {
        return line.replaceAll("\\{@(?:code|literal|link) ([^}]+)}", "$1");
    }

    Binding inBundle(String bundle, String name) {
        return bindings.stream().filter(binding -> binding.bundle() != null
                        && binding.bundle().name().equals(bundle) && binding.member().equals(name))
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing CLI binding for " + bundle + "." + name));
    }

    List<String> members() {
        return bindings.stream().map(Binding::member).toList();
    }

    List<String> suppliedMembers(Map<?, ?> input) {
        return bindings.stream().filter(binding -> binding.bundle() == null && input.containsKey(binding.structuralName()))
                .map(Binding::member).toList();
    }

    void register(CommandSpec spec, boolean inherited) {
        for (var binding : bindings) {
            if (binding.position() >= 0) {
                var index = Integer.toString(binding.position());
                if (spec.positionalParameters().stream().anyMatch(arg -> arg.index().contains(binding.position()))) {
                    throw new IllegalStateException("CLI positional " + index + " already declared in "
                            + spec.qualifiedName() + "; also declared by " + binding.declaration());
                }
                spec.addPositional(PositionalParamSpec.builder().index(index)
                        .arity("1").type(String.class).converters(binding.converter()).required(binding.required())
                        .paramLabel(binding.label()).description(binding.help().toArray(String[]::new)).userObject(binding).build());
            } else if (!binding.options().isEmpty()) {
                var option = OptionSpec.builder(binding.options().toArray(String[]::new)).arity("1").type(String.class)
                        .converters(binding.converter()).required(binding.required())
                        .description(binding.help().toArray(String[]::new)).paramLabel(binding.label()).userObject(binding);
                if (inherited) option.scopeType(CommandLine.ScopeType.INHERIT);
                addOption(spec, option.build());
            }
        }
    }

    static void addOption(CommandSpec spec, OptionSpec option) {
        for (var name : option.names()) {
            var existing = spec.findOption(name);
            if (existing != null || Arrays.stream(option.names()).filter(name::equals).count() > 1) {
                throw new IllegalStateException("CLI option " + name + " conflicts in " + spec.qualifiedName()
                        + ": " + declaration(existing == null ? option : existing) + " and " + declaration(option));
            }
        }
        spec.addOption(option);
    }

    private static String declaration(OptionSpec option) {
        if (option.userObject() instanceof Binding binding) {
            return binding.declaration() + " (" + binding.path() + ")";
        }
        return "built-in " + option.longestName();
    }

    static String optionHelp(CommandLine.Help help) {
        var ordinary = new ArrayList<OptionSpec>();
        var sections = new LinkedHashMap<Bundle, List<OptionSpec>>();
        for (var option : help.commandSpec().options()) {
            if (option.hidden()) continue;
            if (option.userObject() instanceof Binding binding && binding.bundle() != null) {
                sections.computeIfAbsent(binding.bundle(), ignored -> new ArrayList<>()).add(option);
            } else {
                ordinary.add(option);
            }
        }
        var result = new StringBuilder(optionRows(help, ordinary));
        sections.forEach((bundle, options) -> {
            result.append(System.lineSeparator()).append(bundle.heading()).append(System.lineSeparator());
            if (!bundle.description().isBlank()) {
                result.append(bundle.description()).append(System.lineSeparator());
            }
            result.append(optionRows(help, options));
        });
        return result.toString();
    }

    private static String optionRows(CommandLine.Help help, List<OptionSpec> options) {
        return help.optionListExcludingGroups(options, help.createDefaultLayout(),
                help.createDefaultOptionSort(), help.parameterLabelRenderer());
    }

    Map<String, Object> bind(CommandLine.ParseResult parsed, Map<String, ?> config, Map<String, String> sources) {
        for (var binding : bindings) {
            if (binding.cliOnly() && configScope(config, binding).containsKey(binding.structuralName())) {
                throw new InputFailure("Config input is not allowed at " + binding.path());
            }
        }
        var result = new LinkedHashMap<String, Object>(config);
        var bundles = new LinkedHashMap<Bundle, Map<String, Object>>();
        for (var binding : bindings) {
            // An inherited binding belongs to this schema even when matched after the verb.
            var child = parsed.subcommand();
            var match = child != null && binding.position() < 0 && binding.matches(child) ? child : parsed;
            if (!binding.matches(match)) continue;
            var target = binding.bundle() == null ? result : bundles.computeIfAbsent(binding.bundle(),
                    bundle -> bundleInput(config, bundle.name()));
            target.put(binding.structuralName(), binding.matched(match));
            sources.put(binding.member(), "argv");
        }
        bundles.forEach((bundle, values) -> result.put(bundle.name(), values));
        return result;
    }

    static Map<String, Object> bundleInput(Map<String, ?> input, String bundle) {
        var result = new LinkedHashMap<String, Object>();
        bundleValues(input, bundle).forEach((key, value) -> {
            if (!(key instanceof String member)) throw new InputFailure("Expected a config member name for " + bundle);
            result.put(member, value);
        });
        return result;
    }

    private static Map<?, ?> configScope(Map<String, ?> config, Binding binding) {
        return binding.bundle() == null ? config : bundleValues(config, binding.bundle().name());
    }

    private static Map<?, ?> bundleValues(Map<String, ?> config, String name) {
        if (!config.containsKey(name)) return Map.of();
        if (!(config.get(name) instanceof Map<?, ?> values)) {
            throw new InputFailure("Expected a config mapping for " + name);
        }
        return values;
    }
}
