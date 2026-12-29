// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import io.schelm.api.Application;
import io.schelm.api.FactBindings;
import io.schelm.binding.AuthoredModelProperty;
import io.schelm.binding.BindingNames;
import io.schelm.binding.FromModel;
import io.schelm.binding.Requires;
import io.schelm.distribution.ProductDescriptor;
import io.schelm.distribution.PreparedProduct;
import io.schelm.projection.CanvasConstructor;
import io.schelm.projection.Donor;
import io.schelm.renderexec.RunKey;
import io.schelm.renderscript.FromBinding;

import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/** Admitted occurrences and their compiled inputs. Resolving a plan never calls a view constructor. */
public final class SelectedPreparation {
    sealed interface Input permits ModelInput, Requirement {
        AnnotatedElement declaration();
    }
    record ModelInput(AnnotatedElement declaration) implements Input {}
    record Requirement(AnnotatedElement declaration, String localRole, Class<?> contract, String key, Method selector) implements Input {}
    record Occurrence(String mount, String member, Path owner, PreparationSource source, Constructor<?> constructor, List<Input> inputs) {
        String scope() { return mount == null ? "" : mount; }
    }

    sealed interface BoundInput permits BoundModel, BoundFact {
        Object value();
    }
    record BoundModel(Object value) implements BoundInput {}
    record BoundFact(FactBindings.DeclaredFact selection) implements BoundInput {
        @Override public Object value() { return selection.value(); }
    }

    record Resolved(Occurrence occurrence, List<BoundInput> arguments) {
        Object construct() throws ReflectiveOperationException {
            return construct(() -> {});
        }

        Object construct(Runnable delivered) throws ReflectiveOperationException {
            Object view;
            try {
                view = occurrence.constructor().newInstance(arguments.stream().map(BoundInput::value).toArray());
            } catch (InvocationTargetException failure) {
                delivered.run();
                if (failure.getCause() instanceof RuntimeException runtime) throw runtime;
                if (failure.getCause() instanceof Error error) throw error;
                throw failure;
            }
            delivered.run();
            return view;
        }
    }

    private final List<Occurrence> occurrences;
    private final Predicate<Class<?>> sourceAdmission;
    private final PreparedProduct product;

    private SelectedPreparation(List<Occurrence> occurrences, Predicate<Class<?>> sourceAdmission, PreparedProduct product) {
        this.occurrences = List.copyOf(occurrences);
        this.sourceAdmission = sourceAdmission;
        this.product = product;
    }

    /** The producer and runtime admit the same declaration and compiled ABI without constructing code or Models. */
    public static SelectedPreparation admit(ProductDescriptor descriptor, Function<String, Path> memberPath,
            Class<?> application, ClassLoader loader, Predicate<Class<?>> admittedContract) throws ClassNotFoundException {
        return admit(descriptor, memberPath, application, loader, admittedContract, null);
    }

    static SelectedPreparation admit(PreparedProduct product, Class<?> application, ClassLoader loader,
            Predicate<Class<?>> admittedContract) throws ClassNotFoundException {
        return admit(product.descriptor(), product.directory()::resolve, application, loader, admittedContract, product);
    }

    private static SelectedPreparation admit(ProductDescriptor descriptor, Function<String, Path> memberPath,
            Class<?> application, ClassLoader loader, Predicate<Class<?>> admittedContract, PreparedProduct product) throws ClassNotFoundException {
        if (descriptor.preparationViews().isEmpty()) return new SelectedPreparation(List.of(), ignored -> false, product);
        var jars = descriptor.jars().stream().map(memberPath).map(path -> path.toAbsolutePath().normalize().toUri()).toList();
        Predicate<Class<?>> sourceAdmission = type -> {
            if (!sameClass(type, loader)) return false;
            if (OperationsContracts.isEngineApi(type)) return true;
            var source = type.getProtectionDomain().getCodeSource();
            if (source == null || !source.getLocation().getProtocol().equals("file")) return false;
            return jars.contains(Path.of(URI.create(source.getLocation().toExternalForm())).toAbsolutePath().normalize().toUri());
        };
        var sourceByMember = new HashMap<String, PreparationSource>();
        var occurrences = new ArrayList<Occurrence>();
        for (var view : descriptor.preparationViews()) {
            Class<?> type = Class.forName(view.getType(), false, loader);
            Path owner = memberPath.apply(view.getJar());
            PackageRendererLoader.requireRootSource(type, owner, "preparation.views.jar");
            String member = view.getSourceMember();
            var source = sourceByMember.get(member);
            if (source == null) {
                source = PreparationSource.admit(application, member);
                if (!sourceAdmission.test(source.type())) throw source.invalid("declared Schema is outside the admitted artifacts");
                sourceByMember.put(member, source);
            }
            occurrences.add(admitOccurrence(type, view.getMount(), view.getJar(), owner, source, sourceAdmission, admittedContract));
        }
        return new SelectedPreparation(occurrences, sourceAdmission, product);
    }

    private static boolean sameClass(Class<?> type, ClassLoader loader) {
        try {
            return Class.forName(type.getName(), false, loader) == type;
        } catch (ClassNotFoundException failure) {
            return false;
        }
    }

    static Occurrence admitOccurrence(Class<?> type, String mount, Path owner, PreparationSource source,
            Predicate<Class<?>> admittedSource, Predicate<Class<?>> admittedContract) {
        return admitOccurrence(type, mount, null, owner, source, admittedSource, admittedContract);
    }

    private static Occurrence admitOccurrence(Class<?> type, String mount, String member, Path owner, PreparationSource source,
            Predicate<Class<?>> admittedSource, Predicate<Class<?>> admittedContract) {
        if (!Modifier.isPublic(type.getModifiers()) || Modifier.isAbstract(type.getModifiers()) || type.isEnum()
                || (type.isMemberClass() && !Modifier.isStatic(type.getModifiers())))
            throw new IllegalArgumentException("Preparation view requires a public concrete class: " + type.getName());
        var constructors = type.getDeclaredConstructors();
        boolean canvas = Arrays.stream(constructors).anyMatch(c -> c.isAnnotationPresent(CanvasConstructor.class))
                || Arrays.stream(type.getDeclaredFields()).anyMatch(f -> f.isAnnotationPresent(Donor.class));
        Constructor<?> constructor;
        List<? extends AnnotatedElement> declarations;
        if (canvas) {
            var donors = CanvasDonors.admit(type, ignored -> false,
                    field -> field.isAnnotationPresent(Requires.class) || field.isAnnotationPresent(FromModel.class));
            constructor = donors.constructor();
            declarations = donors.fields();
            for (var parameter : constructor.getParameters()) {
                if (parameter.isAnnotationPresent(Requires.class) || parameter.isAnnotationPresent(FromModel.class)
                        || parameter.isAnnotationPresent(FromBinding.class))
                    throw new IllegalArgumentException(type.getName() + " must declare preparation inputs on Canvas donor fields");
            }
        } else {
            var publicConstructors = Arrays.stream(constructors).filter(c -> Modifier.isPublic(c.getModifiers())).toList();
            if (publicConstructors.size() != 1 || publicConstructors.getFirst().isSynthetic() || publicConstructors.getFirst().getParameterCount() == 0)
                throw new IllegalArgumentException(type.getName() + " requires one public preparation constructor with declared inputs");
            constructor = publicConstructors.getFirst();
            declarations = List.of(constructor.getParameters());
        }
        var arguments = new ArrayList<Input>();
        var parameters = constructor.getParameters();
        for (int position = 0; position < parameters.length; position++) {
            var parameter = parameters[position];
            var declaration = declarations.get(position);
            if (!parameter.isNamePresent()) throw invalid(type.getName(), "requires retained input names");
            var input = type.getName() + "#" + parameter.getName();
            var requirement = declaration.getAnnotation(Requires.class);
            var model = declaration.isAnnotationPresent(FromModel.class);
            if (model == (requirement != null) || declaration.isAnnotationPresent(FromBinding.class))
                throw invalid(input, "expected exactly one @FromModel or @Requires");
            if (model) {
                if (!parameter.getType().isAssignableFrom(source.type()) || !admittedSource.test(parameter.getType()))
                    throw invalid(input, "cannot accept admitted Model source " + source.type().getName());
                arguments.add(new ModelInput(declaration));
            } else {
                if (!parameter.getName().matches("[A-Za-z0-9][A-Za-z0-9_-]*")) throw invalid(input, "invalid role segment");
                Class<?> contract = requirement.type() == Void.class ? parameter.getType() : requirement.type();
                if (contract.isPrimitive() || !parameter.getType().isAssignableFrom(contract) || !admittedContract.test(contract))
                    throw invalid(input, "requires an admitted exact contract compatible with the input: " + contract.getName());
                Method selector = null;
                boolean defaultName = requirement.value().equals(BindingNames.DEFAULT_NAME);
                if (!requirement.from().equals(BindingNames.NO_SELECTOR)) {
                    if (!defaultName) throw invalid(input, "declare either a fixed key or a Model selector");
                    selector = BindingNames.propertyGetter(source.type(), requirement.from());
                    if (selector == null || selector.getReturnType() != String.class
                            || !Modifier.isPublic(selector.getDeclaringClass().getModifiers()))
                        throw invalid(input, "expected one public String selector on " + source.type().getName());
                } else if (!defaultName && !RunKey.isQualifiedName(requirement.value())) {
                    throw invalid(input, "expected a qualified key name");
                }
                String key = selector != null ? null : defaultName ? RunKey.forType(contract).name() : requirement.value();
                arguments.add(new Requirement(declaration, parameter.getName(), contract, key, selector));
            }
        }
        return new Occurrence(mount, member, owner, source, constructor, List.copyOf(arguments));
    }

    List<Occurrence> occurrences() { return occurrences; }
    PreparedProduct product() { return product; }

    List<Resolved> resolve(Application application, FactBindings bindings) {
        var values = new SourceValues(application, false);
        var resolved = new ArrayList<Resolved>();
        for (var occurrence : occurrences) {
            var source = occurrence.source();
            if (occurrence.inputs().stream().anyMatch(ModelInput.class::isInstance)) values.source(source);
            var arguments = new ArrayList<BoundInput>();
            for (var input : occurrence.inputs()) {
                if (input instanceof ModelInput) {
                    arguments.add(new BoundModel(values.known(source)));
                } else if (input instanceof Requirement requirement) {
                    var selection = bindings.bindDeclared(occurrence.mount(), requirement.localRole(), source.member(),
                            () -> values.known(source), requirement.contract(), () -> values.key(requirement, source));
                    arguments.add(new BoundFact(selection));
                }
            }
            resolved.add(new Resolved(occurrence, List.copyOf(arguments)));
        }
        return List.copyOf(resolved);
    }

    /** Prebind every selected input, then construct the views in descriptor order. */
    public FactBindings construct(Application application, FactBindings bindings) throws ReflectiveOperationException {
        return construct(application, bindings, null);
    }

    /** Observe argument delivery for selected constructors actually entered in this invocation. */
    public FactBindings construct(Application application, FactBindings bindings,
            Consumer<PreparationCompleteness.Delivery> observer) throws ReflectiveOperationException {
        if (occurrences.isEmpty()) return bindings;
        var resolved = resolve(application, bindings);
        Map<String, Object> views = new LinkedHashMap<>();
        for (var view : resolved) {
            if (observer == null) {
                views.put(view.occurrence().scope(), view.construct());
                continue;
            }
            views.put(view.occurrence().scope(),
                    view.construct(() -> PreparationCompleteness.deliveries(this, view).forEach(observer)));
        }
        return bindings.withViews(views);
    }

    final class SourceValues {
        private record Read<T>(T value, PreparationInputFailure failure) {
            T get() {
                if (failure != null) throw failure;
                return value;
            }
        }

        private final Application application;
        private final boolean inspect;
        private final Map<PreparationSource, Read<Object>> sources = new HashMap<>();
        private final Map<Object, Map<String, Read<String>>> keys = new IdentityHashMap<>();

        SourceValues(Application application, boolean inspect) {
            this.application = application;
            this.inspect = inspect;
        }

        Object known(PreparationSource source) {
            var read = sources.get(source);
            return source.member() == null ? application : read == null ? null : read.value();
        }

        Object source(PreparationSource source) {
            return sources.computeIfAbsent(source, declared -> read(() -> {
                if (inspect && application == null) return null;
                Object value = declared.read(application, inspect);
                if (value != null && !sourceAdmission.test(value.getClass()))
                    throw source.invalid("completed Model is outside the admitted artifacts");
                return value;
            })).get();
        }

        String key(Requirement requirement, PreparationSource source) {
            if (requirement.selector() == null) return requirement.key();
            if (inspect && !AuthoredModelProperty.matches(source.type(), requirement.selector())) return null;
            Object receiver = source(source);
            if (receiver == null) return null;
            return keys.computeIfAbsent(receiver, ignored -> new HashMap<>())
                    .computeIfAbsent(requirement.selector().getName(),
                            ignored -> read(() -> readKey(requirement.selector(), receiver, source))).get();
        }

        private static <T> Read<T> read(java.util.function.Supplier<T> action) {
            try {
                return new Read<>(action.get(), null);
            } catch (PreparationInputFailure failure) {
                return new Read<>(null, failure);
            }
        }
    }

    private static String readKey(Method selector, Object source, PreparationSource declaration) {
        Object value;
        try {
            value = selector.invoke(source);
        } catch (InvocationTargetException failure) {
            throw declaration.unreadable("could not read selector " + selector.getName(), failure);
        } catch (IllegalAccessException failure) {
            throw declaration.invalid("could not read selector " + selector.getName());
        }
        if (!(value instanceof String text) || !RunKey.isQualifiedName(text))
            throw declaration.invalid("selector " + selector.getName() + " did not return a qualified key");
        return text;
    }

    private static IllegalArgumentException invalid(String input, String reason) {
        return new PreparationInputFailure(PreparationInputFailure.Site.INPUT, input, reason);
    }
}
