// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import io.schelm.api.Application;
import io.schelm.api.Fact;
import io.schelm.api.FactBindings;
import io.schelm.binding.BindingNames;
import io.schelm.binding.FromModel;
import io.schelm.binding.Requires;
import io.schelm.distribution.ProductDescriptor;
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
import java.util.function.Function;
import java.util.function.Predicate;

/** Admitted occurrences and their compiled inputs. Resolving a plan never calls a view constructor. */
public final class SelectedPreparation {
    sealed interface Input permits ModelInput, Requirement {
        AnnotatedElement declaration();
    }
    record ModelInput(AnnotatedElement declaration) implements Input {}
    record Requirement(AnnotatedElement declaration, String localRole, Class<?> contract, String key, Method selector) implements Input {}
    record Occurrence(String mount, Path owner, PreparationSource source, Constructor<?> constructor, List<Input> inputs) {
        String scope() { return mount == null ? "" : mount; }
    }

    sealed interface BoundInput permits BoundModel, BoundFact {
        Object value();
    }
    record BoundModel(Object value) implements BoundInput {}
    record BoundFact(FactBindings.DeclaredFact<?> selection) implements BoundInput {
        @Override public Object value() { return selection.value(); }
    }

    record Resolved(Occurrence occurrence, List<BoundInput> arguments) {
        Object construct() throws ReflectiveOperationException {
            try {
                return occurrence.constructor().newInstance(arguments.stream().map(BoundInput::value).toArray());
            } catch (InvocationTargetException failure) {
                if (failure.getCause() instanceof RuntimeException runtime) throw runtime;
                if (failure.getCause() instanceof Error error) throw error;
                throw failure;
            }
        }
    }

    private final List<Occurrence> occurrences;
    private final Predicate<Class<?>> sourceAdmission;

    private SelectedPreparation(List<Occurrence> occurrences, Predicate<Class<?>> sourceAdmission) {
        this.occurrences = List.copyOf(occurrences);
        this.sourceAdmission = sourceAdmission;
    }

    /** Engine API classes and JDK classes are shared without a Package contract anchor. */
    public static boolean engineContract(Class<?> type) {
        var source = type.getProtectionDomain().getCodeSource();
        return type.getClassLoader() == null || type.getClassLoader() == ClassLoader.getPlatformClassLoader()
                || (source != null && source.getLocation().equals(Fact.class.getProtectionDomain().getCodeSource().getLocation()));
    }

    /** The producer and runtime admit the same declaration and compiled ABI without constructing code or Models. */
    public static SelectedPreparation admit(ProductDescriptor descriptor, Function<String, Path> memberPath,
            Class<?> application, ClassLoader loader, Predicate<Class<?>> admittedContract) throws ClassNotFoundException {
        if (descriptor.preparationViews().isEmpty()) return new SelectedPreparation(List.of(), ignored -> false);
        var jars = descriptor.jars().stream().map(memberPath).map(path -> path.toAbsolutePath().normalize().toUri()).toList();
        Predicate<Class<?>> sourceAdmission = type -> {
            if (!sameClass(type, loader)) return false;
            if (admittedContract.test(type)) return true;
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
            occurrences.add(admitOccurrence(type, view.getMount(), owner, source, sourceAdmission, admittedContract));
        }
        return new SelectedPreparation(occurrences, sourceAdmission);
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
        return new Occurrence(mount, owner, source, constructor, List.copyOf(arguments));
    }

    List<Occurrence> occurrences() { return occurrences; }

    List<Resolved> resolve(Application application, FactBindings bindings) {
        var sources = new HashMap<PreparationSource, Object>();
        var keys = new IdentityHashMap<Object, Map<String, String>>();
        var resolved = new ArrayList<Resolved>();
        for (var occurrence : occurrences) {
            var source = occurrence.source();
            if (occurrence.inputs().stream().anyMatch(ModelInput.class::isInstance)) readSource(application, sources, source);
            var arguments = new ArrayList<BoundInput>();
            for (var input : occurrence.inputs()) {
                if (input instanceof ModelInput) {
                    arguments.add(new BoundModel(sources.get(source)));
                } else if (input instanceof Requirement requirement) {
                    var selection = bindings.bindDeclared(occurrence.mount(), requirement.localRole(), source.member(),
                            () -> source.member() == null ? application : sources.get(source), requirement.contract(), () -> {
                        if (requirement.selector() == null) return requirement.key();
                        Object receiver = readSource(application, sources, source);
                        return keys.computeIfAbsent(receiver, ignored -> new HashMap<>())
                                .computeIfAbsent(requirement.selector().getName(), ignored -> key(requirement.selector(), receiver, source));
                    });
                    arguments.add(new BoundFact(selection));
                }
            }
            resolved.add(new Resolved(occurrence, List.copyOf(arguments)));
        }
        return List.copyOf(resolved);
    }

    /** Prebind every selected input, then construct the views in descriptor order. */
    public FactBindings construct(Application application, FactBindings bindings) throws ReflectiveOperationException {
        if (occurrences.isEmpty()) return bindings;
        var resolved = resolve(application, bindings);
        Map<String, Object> views = new LinkedHashMap<>();
        for (var view : resolved) views.put(view.occurrence().scope(), view.construct());
        return bindings.withViews(views);
    }

    private Object readSource(Application application, Map<PreparationSource, Object> sources, PreparationSource source) {
        return sources.computeIfAbsent(source, declared -> {
            Object value = declared.read(application);
            if (!sourceAdmission.test(value.getClass())) throw source.invalid("completed Model is outside the admitted artifacts");
            return value;
        });
    }

    private static String key(Method selector, Object source, PreparationSource declaration) {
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
