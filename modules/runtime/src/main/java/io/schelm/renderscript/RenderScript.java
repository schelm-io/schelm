// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.binding.Provides;
import io.schelm.binding.ProvisionDeclarations;
import io.schelm.binding.Requires;

import io.schelm.renderexec.ExecutionContext;
import io.schelm.renderexec.RenderExecutionException;
import io.schelm.renderexec.RenderExecutionException.Phase;
import io.schelm.renderexec.RunKey;
import io.schelm.renderexec.RunValues;
import groovy.lang.Closure;
import groovy.lang.Script;
import io.schelm.targets.TargetResource;
import io.schelm.targets.TreeBuilder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.codehaus.groovy.runtime.typehandling.DefaultTypeTransformation;

/**
 * Base class of a selected RenderScript. Only explicit {@code render} calls contribute roots to the output;
 * ordinary expressions and the Script's return value do not emit resources. Registered factories control typed
 * Builder delegation, while the tree overload delegates to {@link TreeBuilder}.
 *
 * <p>Declare values shared by entries with {@link Requires} and {@link Provides} on typed top-level locals.
 * The protected declaration and construction methods are compiler hooks, not an authoring API.
 */
public abstract class RenderScript extends Script {
    private interface Publication {
        void publish(RunValues shared) throws ReflectiveOperationException;
    }

    private record Active(TargetCatalog targets, ExecutionContext context, List<Publication> provided) {}
    private volatile Active active;
    private List<ProjectionInputs> projectionInputs;
    // The guard retains only the detached context shell after execution.
    private volatile Runnable guard;

    /**
     * Supplies compiler-generated provider declarations.
     *
     * @return the entry's declared shared-value keys; empty when it provides no values
     * @see Provides
     */
    protected Set<RunKey<?>> providedSharedKeys() { return Set.of(); }

    /**
     * Supplies compiler-generated consumer declarations.
     *
     * @return the entry's declared shared-value keys; empty when it requires no values
     * @see Requires
     */
    protected Set<RunKey<?>> requiredSharedKeys() { return Set.of(); }

    /**
     * Supplies compiler-generated Canvas construction sites.
     *
     * @return Canvas classes in authored declaration order, including repeated uses of the same class
     */
    protected List<Class<?>> projectedCanvasSites() { return List.of(); }

    /**
     * Collects generated declarations in authored order. Repeated reads share one requirement.
     *
     * @param keys the compiler-generated keys in declaration order
     * @param providing whether these are provider declarations, for which a repeated key is an error
     * @return the unmodifiable ordered set of keys
     * @throws IllegalArgumentException if a provider key is declared more than once
     */
    protected static Set<RunKey<?>> declarationKeys(List<RunKey<?>> keys, boolean providing) {
        var ordered = new LinkedHashSet<RunKey<?>>();
        for (var key : keys) {
            if (!ordered.add(key) && providing)
                throw new IllegalArgumentException("Duplicate declared provider for " + key.name());
        }
        return Collections.unmodifiableSet(ordered);
    }

    private List<ProjectionInputs> projectionInputs() {
        if (projectionInputs == null) {
            projectionInputs = projectedCanvasSites().stream().map(ProjectionInputs::new).toList();
        }
        return projectionInputs;
    }

    final Set<RunKey<?>> declaredProvisions() {
        var explicit = providedSharedKeys();
        if (explicit == null || projectionInputs().isEmpty()) return explicit;
        var keys = new ArrayList<RunKey<?>>(explicit);
        for (var projection : projectionInputs()) {
            for (var provision : projection.provisions()) keys.add(provision.staticKey());
        }
        return declarationKeys(keys, true);
    }

    final Set<RunKey<?>> declaredRequirements() {
        var explicit = requiredSharedKeys();
        if (explicit == null || projectionInputs().isEmpty()) return explicit;
        var requires = new LinkedHashSet<>(explicit);
        for (var projection : projectionInputs()) projection.declare(getBinding(), requires);
        return requires;
    }

    /**
     * Constructs a Canvas at its compiler-generated local declaration.
     *
     * @param script the active entry whose Binding and shared values supply the donors
     * @param site the zero-based construction-site index in authored declaration order
     * @return a fresh Canvas containing the resolved donor references
     * @throws Throwable if donor resolution or Canvas construction fails
     */
    protected static Object constructProjectedCanvas(RenderScript script, int site) throws Throwable {
        var projection = script.projectionInputs().get(site);
        Object view = projection.construct(script.getBinding(), script.sharedValues());
        var reads = new ProvisionDeclarations.Reads();
        for (var provision : projection.provisions()) {
            script.execution().provided().add(shared -> publish(shared, provision.staticKey(), provision.read(view, reads)));
        }
        return view;
    }

    final void initialize(TargetCatalog targets, ExecutionContext context) {
        guard = context::shared;
        active = new Active(targets, context, new ArrayList<>());
    }

    /**
     * Captures a completed local declaration for publication after the entry succeeds.
     *
     * @param <T> the shared contract type
     * @param script the active entry declaring the provider
     * @param key the exact contract Class and name under which to publish
     * @param value the original reference to publish; a null reference is rejected at publication
     */
    protected static <T> void stageProvidedValue(RenderScript script, RunKey<T> key, T value) {
        script.execution().provided().add(shared -> shared.value(key, value));
    }

    final void publishProvidedValues() throws ReflectiveOperationException {
        for (var publication : execution().provided()) publication.publish(sharedValues());
    }

    final void detach() {
        active = null;
        projectionInputs = null;
    }

    /**
     * Reads a shared value at its compiler-generated local declaration.
     *
     * @param <T> the shared contract type
     * @param script the active entry declaring the consumer
     * @param key the exact contract Class and name supplied by an earlier provider
     * @return the original reference published under that key
     */
    protected static <T> T readRequiredValue(RenderScript script, RunKey<T> key) {
        return script.sharedValues().require(key);
    }

    private static <T> void publish(RunValues shared, RunKey<T> key, Object value) {
        shared.value(key, key.type().cast(value));
    }

    private RunValues sharedValues() {
        return execution().context().shared();
    }

    private Active execution() {
        Active current = active;
        if (current == null) {
            Runnable previous = guard;
            if (previous != null) previous.run();
            throw new IllegalStateException("Script has no active entry execution");
        }
        return current;
    }

    /**
     * Constructs a registered target and contributes its rendered output in entry order.
     * The registered factory executes the body using the target's generated Builder and performs its lifecycle
     * and validation. The returned target is the same instance passed to the registered backend.
     *
     * @param <T> the registered root target type
     * @param type the exact registered target Class; a superclass or same-named Class from another loader does not match
     * @param body the configuration closure executed by the target factory with its Builder as delegate
     * @return the constructed target after its output has been contributed
     * @throws RenderExecutionException if target lookup or construction fails in FACTORY, or rendering fails in BACKEND
     */
    public final <T> T render(Class<T> type, Closure<?> body) {
        Active current = execution();
        ExecutionContext context = current.context();
        int root = context.nextRoot();
        String name = type == null ? "<null>" : type.getName();
        Object target;
        TargetCatalog.Registration<?> registration;
        try {
            registration = current.targets().require(type);
            target = registration.create(body);
        } catch (RenderExecutionException failure) {
            throw failure;
        } catch (Exception | LinkageError | AssertionError failure) {
            throw context.fail(Phase.FACTORY, root, name, failure);
        }
        try {
            context.contribute(root, name, registration.render(target));
        } catch (RenderExecutionException failure) {
            throw failure;
        } catch (Exception | LinkageError | AssertionError failure) {
            throw context.fail(Phase.BACKEND, root, name, failure);
        }
        return type.cast(target);
    }

    /**
     * Renders the typed resource when the condition satisfies Groovy truth.
     * A false condition skips the body, factory and backend without allocating an output root.
     * A true condition calls {@link #render(Class, Closure)} once and preserves its result and failure behavior.
     *
     * <p>Groovy evaluates arguments before this method is called. Put lookups and other preparation that should
     * happen only for an emitted resource inside the body.
     *
     * @param <T> the registered root target type
     * @param condition a value interpreted using Groovy truth; for example, null and empty collections are false
     * @param targetType the exact registered target Class used when the condition is true
     * @param body the target Builder configuration closure; it is not invoked when the condition is false
     * @return the constructed target when rendered, or {@code null} when skipped
     * @throws RenderExecutionException if the condition is true and the delegated render call fails
     */
    public final <T> T renderIf(Object condition, Class<T> targetType, Closure<?> body) {
        return DefaultTypeTransformation.castToBoolean(condition) ? render(targetType, body) : null;
    }

    /**
     * Renders one resource written directly as a tree, without a target class. The scope is stated by the caller and
     * never inferred, so the duplicate check treats the resource like a maintained target of the same kind.
     * Tree keys and paths are authored data, not generated Builder properties. Tree rendering must be enabled by
     * the host's target catalog.
     *
     * @param scope the resource's namespaced or cluster scope, as declared by its owning resource definition
     * @param body the configuration closure, delegated to a fresh TreeBuilder with DELEGATE_FIRST resolution
     * @return the built, deeply unmodifiable tree after its output has been contributed
     * @throws NullPointerException if scope is null
     * @throws RenderExecutionException if tree construction fails in FACTORY, or validation or rendering fails in BACKEND
     */
    public final Map<String, Object> render(TargetResource.Scope scope,
            @groovy.lang.DelegatesTo(value = TreeBuilder.class, strategy = Closure.DELEGATE_FIRST) Closure<?> body) {
        Active current = execution();
        ExecutionContext context = current.context();
        int root = context.nextRoot();
        Objects.requireNonNull(scope, "scope");
        Map<String, Object> tree;
        try {
            tree = TreeBuilder.build(body);
        } catch (RenderExecutionException failure) {
            throw failure;
        } catch (Exception | LinkageError | AssertionError failure) {
            throw context.fail(Phase.FACTORY, root, "tree", failure);
        }
        String name = "tree:" + tree.get("apiVersion") + "/" + tree.get("kind");
        try {
            context.contribute(root, name, current.targets().requireTrees().render(tree, scope, context.invocationState()));
        } catch (RenderExecutionException failure) {
            throw failure;
        } catch (Exception | LinkageError | AssertionError failure) {
            throw context.fail(Phase.BACKEND, root, name, failure);
        }
        return tree;
    }
}
