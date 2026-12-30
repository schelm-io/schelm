// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import com.blackbuild.klum.ast.runtime.KlumObjectSupport;
import io.schelm.api.Application;
import io.schelm.api.Environment;
import io.schelm.api.Fact;
import io.schelm.api.FactAssignments;
import io.schelm.api.FactBindings;
import io.schelm.api.FactInventory;
import io.schelm.api.FactSelectionFailure;
import io.schelm.binding.AuthoredModelProperty;
import io.schelm.binding.BindingNames;
import io.schelm.binding.Requires;
import io.schelm.distribution.PreparedProduct;
import io.schelm.renderexec.RunKey;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.Consumer;

import static io.schelm.runtime.PreparationDocumentation.text;

/** Callable evidence for one admitted selected preparation scope. */
public final class PreparationCompleteness {
    public enum Status { SATISFIED, MISSING, INCOMPATIBLE, CONFLICTING, PENDING }
    public enum InventoryStatus { COMPLETE, CONFLICTING, INVALID, PENDING }
    public enum SelectorKind { FIXED, TYPE_DEFAULT, MODEL_PROPERTY }
    public enum Mode { NAMED, ASSIGNMENT }
    public enum ImperativeDemand { UNASSESSED }
    public enum AssignmentStatus { UNVERIFIED }
    public enum Site { APPLICATION_ADMISSION, INVENTORY, SOURCE, SELECTOR, DESCRIPTION }
    public enum Assessment { SATISFIED, INCOMPLETE, PARTIAL }
    public enum ApplicationInput { COMPLETED, UNAVAILABLE, INVALID }
    public enum ExecutionAssessment { UNASSESSED }
    public enum ProblemKind {
        INVALID_APPLICATION(Assessment.INCOMPLETE), INVALID_ASSIGNMENTS(Assessment.INCOMPLETE),
        INVALID_INVENTORY(Assessment.INCOMPLETE), INVALID_SOURCE(Assessment.INCOMPLETE),
        INVALID_SELECTOR(Assessment.INCOMPLETE), TRIVIAL_ASSIGNMENTS(Assessment.INCOMPLETE),
        UNRESOLVED_REQUIREMENT(Assessment.PARTIAL), DESCRIPTION_UNAVAILABLE(Assessment.SATISFIED);

        private final Assessment effect;
        ProblemKind(Assessment effect) { this.effect = effect; }
    }

    public record PackageId(String id, String version, String archiveSha256, String descriptorSha256) {}
    public record Member(String path, String sha256) {}
    public record Type(String name, Member member) {}
    public record DeclarationId(String owner, String member, int argument, String jarSha256) {}
    public record Occurrence(PackageId application, Member viewJar, String mount, String sourceMember, Type sourceType) {}
    public record InputId(DeclarationId declaration, Occurrence occurrence) {}
    public record Selector(SelectorKind kind, String value) {}
    public record Requirement(InputId id, String role, Type contract, Selector selector, String prose) {}
    public record SourceInput(InputId id, Type inputType, Status status, String origin) {}
    public record Assignment(String handle, String origin, String member) {}
    /** Supplied assignment whose role has no selected declaration to inspect. */
    public record UnverifiedAssignment(String role, Assignment assignment, AssignmentStatus status) {}
    public record Alias(Type contract, String key, String publicationOrigin) {}
    public record Resolution(Mode mode, String handle, String matchedKey, String publicationOrigin,
                             String factOrigin, String replacedOrigin, String replacementDeclaration,
                             List<String> eligibleAliases, Assignment assignment) {}
    public record Binding(Requirement declaration, Status status, String sourceOrigin,
                          String evaluatedKey, Assignment assignment, Resolution resolution) {}
    public record InventoryFact(String handle, Type concreteType, String origin, String replacedOrigin,
                                String replacementDeclaration, String description,
                                List<Type> contracts, List<Alias> aliases) {}
    public record PendingPublication(String handle, Type contract, String key, String origin, boolean effective) {}
    public record Conflict(Type contract, String key, String firstOrigin, String secondOrigin, boolean effective) {}
    public record Inventory(PackageId operator, InventoryStatus status, boolean visibilityPending, List<InventoryFact> facts,
                            List<PendingPublication> pending, List<Conflict> conflicts) {}
    public record Problem(Site site, InputId input, String subject, String reason, ProblemKind kind) {}
    public record Report(String stage, boolean applicationScopeAvailable, PackageId application,
                         ApplicationInput applicationInput, ImperativeDemand imperativeDemand,
                         Inventory inventory, List<SourceInput> sources, List<Binding> bindings,
                         List<UnverifiedAssignment> unverifiedAssignments, List<Problem> problems) {
        /** The assessment covers the selected declarations and the supplied inspection evidence. */
        public Assessment assessment() {
            if (applicationInput == ApplicationInput.INVALID
                    || inventory.status() == InventoryStatus.INVALID || inventory.status() == InventoryStatus.CONFLICTING
                    || sources.stream().anyMatch(row -> isBlocker(row.status()))
                    || bindings.stream().anyMatch(row -> isBlocker(row.status()))
                    || problems.stream().anyMatch(problem -> problem.kind().effect == Assessment.INCOMPLETE))
                return Assessment.INCOMPLETE;
            if (!applicationScopeAvailable || applicationInput != ApplicationInput.COMPLETED
                    || inventory.status() != InventoryStatus.COMPLETE
                    || sources.stream().anyMatch(row -> row.status() != Status.SATISFIED)
                    || bindings.stream().anyMatch(row -> row.status() == Status.PENDING)
                    || !unverifiedAssignments.isEmpty()
                    || problems.stream().anyMatch(problem -> problem.kind().effect == Assessment.PARTIAL))
                return Assessment.PARTIAL;
            return Assessment.SATISFIED;
        }

        public ExecutionAssessment jointPreparation() { return ExecutionAssessment.UNASSESSED; }
        public ExecutionAssessment rendering() { return ExecutionAssessment.UNASSESSED; }

        private static boolean isBlocker(Status status) {
            return status == Status.MISSING || status == Status.INCOMPATIBLE || status == Status.CONFLICTING;
        }
    }
    public record Delivery(InputId input, String sourceOrigin, Resolution fact) {}

    private final SelectedPreparation preparation;
    private final PreparedProduct operator;
    private final Predicate<Class<?>> admittedContract;
    private final Class<?> application;
    private final Class<?> environment;

    private PreparationCompleteness(SelectedPreparation preparation, PreparedProduct operator,
            Predicate<Class<?>> admittedContract, Class<?> application, Class<?> environment) {
        this.preparation = preparation;
        this.operator = operator;
        this.admittedContract = admittedContract;
        this.application = application;
        this.environment = environment;
    }

    /** Admit the compiled selected scope using the caller's verified Package class space. */
    public static PreparationCompleteness admit(PreparedProduct application, PreparedProduct operator,
            ClassLoader loader) throws ReflectiveOperationException {
        Class<?> root = application.metadata().rootType("application", Application.class, loader);
        PackageRendererLoader.requireRootSource(root, application.role("applicationJar"), "applicationJar");
        Class<?> environment = operator.metadata().rootType("environment", Environment.class, loader);
        PackageRendererLoader.requireRootSource(environment, operator.role("environmentJar"), "environmentJar");
        var contracts = OperationsContracts.admit(application, operator, loader);
        return new PreparationCompleteness(SelectedPreparation.admit(application, root, loader, contracts),
                operator, contracts, root, environment);
    }

    Class<?> applicationType() { return application; }

    /** Inert: inspect only admitted declarations and original member metadata. */
    public Report declarations(String stage) {
        return inspect(stage, null, null, null);
    }

    /** Run only the ordinary selected constructor phase, observing delivery if requested. */
    public FactBindings constructSelected(Application completed, Environment environment, FactAssignments assignments,
            String environmentSource, String assignmentSource, Consumer<Delivery> observer) throws ReflectiveOperationException {
        this.environment.cast(environment);
        application.cast(completed);
        var bindings = FactBindings.forPackage(environment, preparation.product().descriptor().id(), assignments,
                environmentSource, admittedContract, assignmentSource);
        bindings.requireOriginals(type -> originalFact(type, operator, this.environment.getClassLoader()));
        return preparation.construct(completed, bindings, observer);
    }

    /**
     * Evaluate available, independently completed inputs. A null inventory or Model is unavailable;
     * a null assignment Model denotes a selection with no assignments.
     */
    public Report inspect(String stage, Application completed, FactInventory inventory, FactAssignments assignments) {
        return inspect(stage, completed, inventory, assignments, null);
    }

    /** Supply the selected assignment document path when it is available to the host. */
    public Report inspect(String stage, Application completed, FactInventory inventory, FactAssignments assignments, String assignmentSource) {
        var problems = new ArrayList<Problem>();
        var applicationInput = completed == null ? ApplicationInput.UNAVAILABLE : ApplicationInput.COMPLETED;
        if (completed != null && (!application.isInstance(completed) || !preparation.admitsSource(completed.getClass()))) {
            problems.add(new Problem(Site.SOURCE, null, text(application.getName()), "Model differs from the admitted Application",
                    ProblemKind.INVALID_APPLICATION));
            applicationInput = ApplicationInput.INVALID;
            completed = null;
        }
        Inventory evidence = inventory(operator, inventory, environment.getClassLoader(), problems);
        FactInventory available = inventory == null || evidence.status() == InventoryStatus.INVALID
                ? FactInventory.Collector.forInspection(true).finish() : inventory;
        var descriptor = preparation.product().descriptor();
        FactBindings bindings = null;
        try {
            bindings = FactBindings.forInspection(available, descriptor.id(), assignments, admittedContract, assignmentSource);
        } catch (IllegalArgumentException invalid) {
            problems.add(new Problem(Site.INVENTORY, null, null, "Assignments belong to a different Application",
                    ProblemKind.INVALID_ASSIGNMENTS));
        }
        var values = preparation.new SourceValues(completed, true);
        var docs = new PreparationDocumentation();
        var sources = new ArrayList<SourceInput>();
        var requirements = new ArrayList<Binding>();
        var declaredRoles = new HashSet<String>();
        for (var occurrence : preparation.occurrences()) {
            Object original = null;
            PreparationInputFailure sourceFailure = null;
            if (occurrence.inputs().stream().anyMatch(SelectedPreparation.ModelInput.class::isInstance)) {
                try {
                    original = values.source(occurrence.source());
                } catch (PreparationInputFailure invalid) {
                    sourceFailure = invalid;
                }
            }
            for (int position = 0; position < occurrence.inputs().size(); position++) {
                var input = occurrence.inputs().get(position);
                var id = inputId(preparation.product(), operator, occurrence, position);
                if (input instanceof SelectedPreparation.ModelInput) {
                    if (sourceFailure != null)
                        problems.add(new Problem(Site.SOURCE, id, text(sourceFailure.member()), text(sourceFailure.advice()),
                                ProblemKind.INVALID_SOURCE));
                    sources.add(new SourceInput(id, type(occurrence.constructor().getParameterTypes()[position]),
                            original == null ? Status.PENDING : Status.SATISFIED, origin(original)));
                } else if (input instanceof SelectedPreparation.Requirement required) {
                    String role = occurrence.mount() == null ? required.localRole() : occurrence.mount() + "." + required.localRole();
                    declaredRoles.add(role);
                    var declaration = new Requirement(id, role, type(required.contract()), selector(required),
                            docs.requirement(occurrence, required, position));
                    requirements.add(assess(occurrence, required, declaration, values, bindings, available, problems));
                }
            }
        }
        String origin = bindings == null ? null : bindings.assignmentOrigin();
        List<UnverifiedAssignment> unverified = bindings == null || assignments == null ? List.of() :
                assignments.getRoles().keySet().stream().filter(role -> !declaredRoles.contains(role)).sorted()
                        .map(role -> new UnverifiedAssignment(role, assignment(assignments.getRoles().get(role), origin, role),
                                AssignmentStatus.UNVERIFIED))
                        .toList();
        if (!unverified.isEmpty() && descriptor.preparerType() == null)
            problems.add(new Problem(Site.APPLICATION_ADMISSION, null, text(descriptor.id()),
                    "Trivial preparation cannot consume Fact assignments", ProblemKind.TRIVIAL_ASSIGNMENTS));
        return new Report(text(stage), true, packageId(preparation.product()), applicationInput, ImperativeDemand.UNASSESSED, evidence,
                List.copyOf(sources), List.copyOf(requirements), unverified, List.copyOf(problems));
    }

    /** Inventory evidence remains available when the selected Application scope is unavailable. */
    public static Report inventoryOnly(String stage, PreparedProduct operator, FactInventory inventory) {
        var problems = new ArrayList<Problem>();
        return new Report(text(stage), false, null, ApplicationInput.UNAVAILABLE, ImperativeDemand.UNASSESSED,
                inventory(operator, inventory, null, problems),
                List.of(), List.of(), List.of(), List.copyOf(problems));
    }

    private Binding assess(SelectedPreparation.Occurrence view, SelectedPreparation.Requirement required, Requirement declaration,
            SelectedPreparation.SourceValues values, FactBindings bindings, FactInventory inventory, List<Problem> problems) {
        String handle = bindings == null ? null : bindings.assignedHandle(view.mount(), required.localRole());
        var assignment = handle == null ? null : assignment(handle, bindings.assignmentOrigin(), declaration.role());
        String key = null;
        if (bindings != null && assignment == null) {
            try {
                key = values.key(required, view.source());
            } catch (PreparationInputFailure invalid) {
                problems.add(new Problem(Site.SELECTOR, declaration.id(), text(invalid.member()), text(invalid.advice()),
                        ProblemKind.INVALID_SELECTOR));
            }
        }
        String source = origin(values.known(view.source()));
        String evaluatedKey = required.selector() == null ? null : text(key);
        if (bindings == null || (assignment == null && key == null) || inventory.getVisibilityPending())
            return new Binding(declaration, Status.PENDING, source, evaluatedKey, assignment, null);

        if (assignment == null) {
            var address = new RunKey<>(key, required.contract());
            if (inventory.getConflicts().stream().anyMatch(conflict -> conflict.effective() && conflict.key().equals(address)))
                return new Binding(declaration, Status.CONFLICTING, source, evaluatedKey, null, null);
            boolean exactKnown = inventory.at(address) != null;
            boolean wrongKnown = exactKnown || !inventory.named(key).isEmpty();
            String name = key;
            if (inventory.getPending().stream().anyMatch(pending -> pending.couldPublish(name)
                    && (pending.contract() == required.contract() || !wrongKnown)))
                return new Binding(declaration, Status.PENDING, source, evaluatedKey, null, null);
        }
        try {
            String name = key;
            var selected = bindings.inspectDeclared(view.mount(), required.localRole(), view.source().member(),
                    () -> values.known(view.source()), required.contract(), () -> name);
            return new Binding(declaration, Status.SATISFIED, source, evaluatedKey, assignment, resolution(selected));
        } catch (FactSelectionFailure failure) {
            Status status = switch (failure.getReason()) {
                case MISSING -> Status.MISSING;
                case WRONG_TYPE -> assignment != null && inventory.getPending().stream().anyMatch(pending ->
                        pending.effective() && pending.handle().equals(handle) && pending.contract() == required.contract())
                        ? Status.PENDING : Status.INCOMPATIBLE;
                case AMBIGUOUS, CONFLICT -> Status.CONFLICTING;
                case UNKNOWN_ROLE, UNADMITTED_CONTRACT -> {
                    problems.add(new Problem(Site.APPLICATION_ADMISSION, declaration.id(), declaration.role(), failure.getReason().name(),
                            ProblemKind.UNRESOLVED_REQUIREMENT));
                    yield Status.PENDING;
                }
            };
            return new Binding(declaration, status, source, evaluatedKey, assignment, null);
        }
    }

    private static Assignment assignment(String handle, String origin, String role) {
        return new Assignment(text(handle), text(origin), "/roles/" + role);
    }

    private static Inventory inventory(PreparedProduct operator, FactInventory inventory, ClassLoader loader, List<Problem> problems) {
        if (inventory == null) return new Inventory(packageId(operator), InventoryStatus.PENDING, true, List.of(), List.of(), List.of());
        if (operator != null) {
            var foreign = inventory.getFacts().entrySet().stream()
                    .filter(entry -> !originalFact(entry.getValue().getClass(), operator, loader)).toList();
            if (!foreign.isEmpty()) {
                foreign.forEach(entry -> problems.add(new Problem(Site.INVENTORY, null, text(entry.getKey()),
                        "Fact is outside the admitted Operator artifacts", ProblemKind.INVALID_INVENTORY)));
                return new Inventory(packageId(operator), InventoryStatus.INVALID, true, List.of(), List.of(), List.of());
            }
        }
        var facts = new ArrayList<InventoryFact>();
        inventory.getFacts().forEach((handle, fact) -> {
            var aliases = inventory.publications(handle).stream().map(publication ->
                    new Alias(type(publication.key().type(), null, operator), text(publication.key().name()), text(publication.origin())))
                    .toList();
            var contracts = inventory.contracts(handle).stream().map(contract -> type(contract, null, operator))
                    .sorted(java.util.Comparator.comparing(Type::name)).toList();
            facts.add(new InventoryFact(text(handle), type(fact.getClass(), null, operator),
                    text(inventory.origin(handle)), text(inventory.replacedOrigin(handle)), text(inventory.replacementDeclaration(handle)),
                    description(fact, handle, problems), contracts, aliases));
        });
        var pending = inventory.getPending().stream().map(publication -> new PendingPublication(text(publication.handle()),
                type(publication.contract(), null, operator), text(publication.key()), text(publication.origin()), publication.effective())).toList();
        var conflicts = inventory.getConflicts().stream().map(conflict -> new Conflict(type(conflict.key().type(), null, operator),
                text(conflict.key().name()), text(conflict.firstOrigin()), text(conflict.secondOrigin()), conflict.effective())).toList();
        var status = !conflicts.isEmpty() ? InventoryStatus.CONFLICTING : inventory.getVisibilityPending() || !pending.isEmpty()
                ? InventoryStatus.PENDING : InventoryStatus.COMPLETE;
        return new Inventory(packageId(operator), status, inventory.getVisibilityPending(), List.copyOf(facts), pending, conflicts);
    }

    private static String description(Fact fact, String handle, List<Problem> problems) {
        var getter = BindingNames.propertyGetter(fact.getClass(), "description");
        if (getter == null || getter.getReturnType() != String.class || !AuthoredModelProperty.matches(fact.getClass(), getter)) return null;
        try {
            return text((String) getter.invoke(fact));
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof VirtualMachineError fatal) throw fatal;
            if (failure.getCause() instanceof ThreadDeath fatal) throw fatal;
        } catch (IllegalAccessException ignored) {
            // Keep an unreadable optional description separate from selection.
        }
        problems.add(new Problem(Site.DESCRIPTION, null, text(handle), "Cannot read authored description",
                ProblemKind.DESCRIPTION_UNAVAILABLE));
        return null;
    }

    static List<Delivery> deliveries(SelectedPreparation plan, SelectedPreparation.Resolved resolved) {
        var events = new ArrayList<Delivery>();
        for (int position = 0; position < resolved.arguments().size(); position++) {
            var argument = resolved.arguments().get(position);
            var id = inputId(plan.product(), null, resolved.occurrence(), position);
            if (argument instanceof SelectedPreparation.BoundFact fact)
                events.add(new Delivery(id, text(fact.selection().modelSource()), resolution(fact.selection())));
            else
                events.add(new Delivery(id, origin(argument.value()), null));
        }
        return List.copyOf(events);
    }

    private static Resolution resolution(FactBindings.DeclaredFact selected) {
        var assignment = selected.assignmentMember() == null ? null : new Assignment(text(selected.handle()),
                text(selected.assignmentSource()), selected.assignmentMember());
        return new Resolution(assignment == null ? Mode.NAMED : Mode.ASSIGNMENT, text(selected.handle()),
                text(selected.key()), assignment == null ? text(selected.origin()) : null,
                text(selected.factOrigin()), text(selected.replacedOrigin()), text(selected.replacementDeclaration()),
                selected.aliases().stream().map(PreparationDocumentation::text).toList(), assignment);
    }

    private static Selector selector(SelectedPreparation.Requirement input) {
        var authored = input.declaration().getAnnotation(Requires.class);
        if (input.selector() != null) return new Selector(SelectorKind.MODEL_PROPERTY, text(authored.from()));
        return new Selector(authored.value().equals(BindingNames.DEFAULT_NAME)
                ? SelectorKind.TYPE_DEFAULT : SelectorKind.FIXED, text(input.key()));
    }

    private static InputId inputId(PreparedProduct application, PreparedProduct operator, SelectedPreparation.Occurrence view, int position) {
        var constructor = view.constructor();
        var member = view.member() == null ? null : member(application, view.member());
        var declaration = view.inputs().get(position).declaration();
        String name = declaration instanceof Field field ? field.getName()
                : "<init>(" + String.join(",", Arrays.stream(constructor.getParameterTypes()).map(Class::getName).toList())
                    + ")#" + constructor.getParameters()[position].getName();
        // These are exact declaration and occurrence identities, including grammar-checked mounted role segments.
        var id = new DeclarationId(constructor.getDeclaringClass().getName(), name, position, member == null ? null : member.sha256());
        return new InputId(id, new Occurrence(packageId(application), member, view.mount(), view.source().member(),
                type(view.source().type(), application, operator)));
    }

    private Type type(Class<?> type) { return type(type, preparation.product(), operator); }

    private static boolean originalFact(Class<?> type, PreparedProduct operator, ClassLoader loader) {
        if (OperationsContracts.isEngineApi(type)) return true;
        if (member(type, operator) == null) return false;
        if (loader == null) return true;
        try {
            return Class.forName(type.getName(), false, loader) == type;
        } catch (ClassNotFoundException unavailable) {
            return false;
        }
    }

    private static Type type(Class<?> type, PreparedProduct application, PreparedProduct operator) {
        var member = member(type, application);
        if (member == null) member = member(type, operator);
        return new Type(type.getName(), member);
    }

    private static Member member(Class<?> type, PreparedProduct product) {
        if (product == null || type.getProtectionDomain().getCodeSource() == null) return null;
        var location = type.getProtectionDomain().getCodeSource().getLocation();
        if (!location.getProtocol().equals("file")) return null;
        var defining = Path.of(java.net.URI.create(location.toExternalForm())).toAbsolutePath().normalize();
        for (var name : product.descriptor().jars()) {
            if (product.directory().resolve(name).toAbsolutePath().normalize().equals(defining)) return member(product, name);
        }
        return null;
    }

    private static Member member(PreparedProduct product, String name) {
        return product == null ? null : new Member(text(name), product.memberDigests().get(name));
    }

    private static PackageId packageId(PreparedProduct product) {
        return product == null ? null : new PackageId(text(product.descriptor().id()), text(product.descriptor().version()),
                product.archiveSha256(), product.memberDigests().get("package.yaml"));
    }

    private static String origin(Object original) {
        return original == null ? null : text(KlumObjectSupport.of(original).getConstructionPath());
    }
}
