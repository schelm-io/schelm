// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.renderexec.ExecutionContext;
import io.schelm.renderexec.RenderExecutionException;
import io.schelm.renderexec.RenderExecutionException.Phase;
import io.schelm.renderexec.RunKey;
import io.schelm.renderexec.RunValues;
import groovy.lang.Closure;
import groovy.lang.Script;
import java.util.Set;

/** Ordinary Script: only explicit roots contribute; generated factories control Builder delegation. */
public abstract class RenderScript extends Script {
    private record Active(TargetCatalog targets, ExecutionContext context) {}
    private volatile Active active;
    // The guard retains only the detached context shell after execution.
    private volatile Runnable guard;

    public Set<RunKey<?>> provides() { return Set.of(); }
    public Set<RunKey<?>> requires() { return Set.of(); }

    final void initialize(TargetCatalog targets, ExecutionContext context) {
        guard = context::shared;
        active = new Active(targets, context);
    }

    final void detach() { active = null; }

    /** Access scoped to the current body execution. */
    public final RunValues getShared() {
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
}
