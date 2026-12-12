// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import io.schelm.renderexec.RenderExecutionException.EntryOrigin;
import io.schelm.renderexec.RenderExecutionException.Phase;
import io.schelm.renderplan.PreparedPlan;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Executes only the selected prepared units, returning a ledger after the entire run succeeds. */
public final class RenderExecutor {
    private record Invocation(PreparedPlan.Entry entry, EntryOrigin origin, Map<String, Object> bindings,
                              EntryExecution execution) {}
    private record Declarations(List<RunKey<?>> provides, List<RunKey<?>> requires) {}

    public ContributionLedger execute(PreparedPlan plan, Map<String, ?> bindings) {
        return execute(plan, bindings, null);
    }

    /** {@code invocationState} is handed to every entry's context and never reaches Script bindings. */
    public ContributionLedger execute(PreparedPlan plan, Map<String, ?> bindings, Object invocationState) {
        Objects.requireNonNull(plan, "plan");
        var entries = plan.entries();
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            if (!(entry.unit() instanceof PreparedExecution))
                throw new RenderExecutionException(Phase.EXECUTION, origin(entry, i), null, null,
                    new IllegalArgumentException("Prepared unit does not implement PreparedExecution"));
        }

        var failure = new ExecutionFailure();
        try {
            var invocations = instantiate(entries, new HashMap<>(bindings), failure);
            var declarations = new ArrayList<Declarations>(invocations.size());
            for (var invocation : invocations) {
                declarations.add(new Declarations(
                    collect(invocation, true, failure), collect(invocation, false, failure)));
            }
            var catalog = new RunCatalog(validate(invocations, declarations, failure), failure);
            var completed = new ArrayList<ContributionLedger.Contribution>();
            for (int i = 0; i < invocations.size(); i++) {
                failure.verifySuccess();
                // Once the body has run, the executor no longer owns its executable instance.
                var invocation = invocations.set(i, null);
                var context = new ExecutionContext(invocation.entry(), invocation.bindings(),
                    catalog.open(invocation.origin()), failure, invocationState);
                try {
                    invocation.execution().execute(context);
                    catalog.verifyProvided(context.shared(), declarations.get(i).provides());
                    completed.addAll(context.finish());
                } catch (RenderExecutionException framed) {
                    failure.verifySuccess();
                    throw framed;
                } catch (VirtualMachineError | ThreadDeath fatal) {
                    throw fatal;
                } catch (Throwable cause) {
                    throw context.fail(Phase.EXECUTION, null, null, cause);
                } finally {
                    context.close();
                    failure.active(null);
                }
            }
            failure.complete();
            return new ContributionLedger(completed, List.of());
        } finally {
            failure.close();
        }
    }

    private static ArrayList<Invocation> instantiate(List<PreparedPlan.Entry> entries, Map<String, Object> supplied,
                                                      ExecutionFailure failure) {
        var result = new ArrayList<Invocation>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            var origin = origin(entry, i);
            var bindings = new HashMap<>(supplied);
            try {
                var executable = ((PreparedExecution) entry.unit()).instantiate(bindings);
                result.add(new Invocation(entry, origin, bindings, Objects.requireNonNull(executable, "Entry execution")));
            } catch (VirtualMachineError | ThreadDeath fatal) {
                throw fatal;
            } catch (Throwable cause) {
                throw failure.record(Phase.INSTANTIATION, origin, null, null, cause);
            }
        }
        return result;
    }

    private static List<RunKey<?>> collect(Invocation invocation, boolean providing, ExecutionFailure failure) {
        String operation = providing ? "provides" : "requires";
        var origin = invocation.origin();
        try {
            Set<?> returned = providing ? invocation.execution().provides() : invocation.execution().requires();
            if (returned == null)
                throw new SharedValueException(operation, null, origin, null, null, "Expected a declaration set", null);
            var snapshot = new ArrayList<RunKey<?>>();
            for (Object value : returned) {
                if (!(value instanceof RunKey<?> key))
                    throw new SharedValueException(operation, null, origin, null, null, "Expected a nonnull RunKey", null);
                String problem = RunKey.problem(key);
                if (problem != null)
                    throw new SharedValueException(operation, key, origin, null, null, problem, null);
                snapshot.add(key);
            }
            return List.copyOf(snapshot);
        } catch (VirtualMachineError | ThreadDeath fatal) {
            throw fatal;
        } catch (Throwable cause) {
            throw failure.record(Phase.DECLARATION, origin, null, null, cause);
        }
    }

    private static Map<String, RunCatalog.Provider> validate(List<Invocation> invocations,
                                                             List<Declarations> declarations, ExecutionFailure failure) {
        var providers = new HashMap<String, RunCatalog.Provider>();
        for (int i = 0; i < invocations.size(); i++) {
            var origin = invocations.get(i).origin();
            for (var key : declarations.get(i).provides()) {
                var previous = providers.putIfAbsent(key.name(), new RunCatalog.Provider(key, origin));
                if (previous != null)
                    throw declarationFailure(failure, "provides", key, origin, previous.origin(), "Duplicate declared provider");
            }
        }
        for (int i = 0; i < invocations.size(); i++) {
            var invocation = invocations.get(i);
            for (var key : declarations.get(i).requires()) {
                var provider = providers.get(key.name());
                if (provider == null)
                    throw requirementFailure(failure, invocation, key, null, "Missing declared provider");
                if (provider.key().type() != key.type())
                    throw requirementFailure(failure, invocation, key, provider.origin(),
                        "Provider's declared class " + provider.key().type().getName() + " has a different Class identity");
                if (provider.origin().position() >= i)
                    throw requirementFailure(failure, invocation, key, provider.origin(),
                        "Declared provider must precede its consumer");
            }
        }
        return providers;
    }

    private static RenderExecutionException requirementFailure(ExecutionFailure failure, Invocation invocation,
                                                               RunKey<?> key, EntryOrigin provider, String detail) {
        Throwable contextFailure = null;
        try {
            String context = invocation.execution().requirementContext(key);
            if (context != null && !context.isEmpty()) detail += " (" + context + ")";
        } catch (VirtualMachineError | ThreadDeath fatal) {
            throw fatal;
        } catch (Throwable cause) {
            contextFailure = cause;
        }
        var origin = invocation.origin();
        return failure.record(Phase.DECLARATION, origin, null, null,
            new SharedValueException("requires", key, origin, null, provider, detail, contextFailure));
    }

    private static RenderExecutionException declarationFailure(ExecutionFailure failure, String operation, RunKey<?> key,
                                                                EntryOrigin origin, EntryOrigin provider, String detail) {
        return failure.record(Phase.DECLARATION, origin, null, null,
            new SharedValueException(operation, key, origin, null, provider, detail, null));
    }

    private static EntryOrigin origin(PreparedPlan.Entry entry, int position) {
        return new EntryOrigin(entry.input().source(), entry.rendererId(), position);
    }
}
