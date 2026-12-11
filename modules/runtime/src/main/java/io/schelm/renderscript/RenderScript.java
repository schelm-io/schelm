// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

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
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import org.codehaus.groovy.runtime.typehandling.DefaultTypeTransformation;

/** Ordinary Script: only explicit roots contribute; generated factories control Builder delegation. */
public abstract class RenderScript extends Script {
    private record Active(TargetCatalog targets, ExecutionContext context, List<Consumer<RunValues>> provided) {}
    private volatile Active active;
    private Map<Class<?>, ProjectionInputs> projectionInputs = Map.of();
    // The guard retains only the detached context shell after execution.
    private volatile Runnable guard;

    protected Set<RunKey<?>> providedSharedKeys() { return Set.of(); }
    protected Set<RunKey<?>> requiredSharedKeys() { return Set.of(); }

    /** Lists the projection classes this entry may construct through {@link #project(Class)}. */
    protected Set<Class<?>> projectionTypes() { return Set.of(); }

    /** Collects generated declarations in authored order. Repeated reads share one requirement. */
    protected static Set<RunKey<?>> declarationKeys(List<RunKey<?>> keys, boolean providing) {
        var ordered = new LinkedHashSet<RunKey<?>>();
        for (var key : keys) {
            if (!ordered.add(key) && providing)
                throw new IllegalArgumentException("Duplicate declared provider for " + key.name());
        }
        return Collections.unmodifiableSet(ordered);
    }

    final Set<RunKey<?>> declaredRequirements() {
        var explicit = requiredSharedKeys();
        var selected = Objects.requireNonNull(projectionTypes(), "projectionTypes");
        if (selected.isEmpty() || explicit == null) return explicit;
        var requires = new LinkedHashSet<>(explicit);
        var inputs = new HashMap<Class<?>, ProjectionInputs>();
        for (var type : selected) {
            var plan = new ProjectionInputs(type);
            plan.declare(getBinding(), requires);
            inputs.put(type, plan);
        }
        projectionInputs = Map.copyOf(inputs);
        return requires;
    }

    /** Constructs a declared Canvas projection for the current entry. */
    public final <T> T project(Class<T> type) throws Throwable {
        var shared = sharedValues();
        var plan = projectionInputs.get(Objects.requireNonNull(type, "type"));
        if (plan == null) throw new IllegalArgumentException("Projection " + type.getName() + " was not declared by this entry");
        return type.cast(plan.construct(getBinding(), shared));
    }

    final void initialize(TargetCatalog targets, ExecutionContext context) {
        guard = context::shared;
        active = new Active(targets, context, new ArrayList<>());
    }

    /** Compiler-generated call that captures the value of a completed local declaration. */
    protected static <T> void stageProvidedValue(RenderScript script, RunKey<T> key, T value) {
        script.execution().provided().add(shared -> shared.value(key, value));
    }

    final void publishProvidedValues() {
        for (var publication : execution().provided()) publication.accept(sharedValues());
    }

    final void detach() {
        active = null;
        projectionInputs = Map.of();
    }

    /** Compiler-generated read at the authored local declaration. */
    protected static <T> T readRequiredValue(RenderScript script, RunKey<T> key) {
        return script.sharedValues().require(key);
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
     * Returns the constructed target, or {@code null} when skipped without running the body.
     */
    public final <T> T renderIf(Object condition, Class<T> targetType, Closure<?> body) {
        return DefaultTypeTransformation.castToBoolean(condition) ? render(targetType, body) : null;
    }

    /**
     * Renders one resource written directly as a tree, without a target class. The scope is stated by the caller and
     * never inferred, so the duplicate check treats the resource like a maintained target of the same kind.
     * Returns the built tree.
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
