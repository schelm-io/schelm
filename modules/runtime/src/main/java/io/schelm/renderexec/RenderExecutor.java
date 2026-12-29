// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import io.schelm.renderexec.RenderExecutionException.EntryOrigin;
import io.schelm.renderexec.RenderExecutionException.Phase;
import io.schelm.renderexec.RenderExecutionException.ValueOrigin;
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
        return execute(plan, bindings, invocationState, null);
    }

    /** Prepared values participate in the same declarations and catalog as ordinary selected entries. */
    public ContributionLedger execute(PreparedPlan plan, Map<String, ?> bindings, Object invocationState,
                                      PreparedValues prepared) {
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
            var catalog = new RunCatalog(prepared, failure);
            var invocations = instantiate(entries, new HashMap<>(bindings), failure);
            var declarations = new ArrayList<Declarations>(invocations.size());
            for (var invocation : invocations) {
                declarations.add(new Declarations(
                    collect(invocation, true, failure), collect(invocation, false, failure)));
            }
            validate(invocations, declarations, catalog, failure);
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

    private static void validate(List<Invocation> invocations, List<Declarations> declarations,
                                 RunCatalog catalog, ExecutionFailure failure) {
        for (int i = 0; i < invocations.size(); i++) {
            var origin = invocations.get(i).origin();
            for (var key : declarations.get(i).provides()) {
                var previous = catalog.declare(key, origin);
                if (previous != null)
                    throw declarationFailure(failure, "provides", key, origin, previous.origin(), "Duplicate declared provider");
            }
        }
        for (int i = 0; i < invocations.size(); i++) {
            var origin = invocations.get(i).origin();
            for (var key : declarations.get(i).requires()) {
                var provider = catalog.provider(key);
                if (provider == null) {
                    var alternatives = catalog.sameNameProviders(key);
                    if (!alternatives.isEmpty())
                        throw declarationFailure(failure, "requires", key, origin, alternatives.getFirst().value().origin(),
                                RunCatalog.wrongContract(alternatives));
                    throw declarationFailure(failure, "requires", key, origin, null, "Missing declared provider");
                }
                if (provider.origin() instanceof EntryOrigin ordinary && ordinary.position() >= i)
                    throw declarationFailure(failure, "requires", key, origin, provider.origin(),
                        "Declared provider must precede its consumer");
            }
        }
    }

    private static RenderExecutionException declarationFailure(ExecutionFailure failure, String operation, RunKey<?> key,
                                                                EntryOrigin origin, ValueOrigin provider, String detail) {
        return failure.record(Phase.DECLARATION, origin, null, null,
            new SharedValueException(operation, key, origin, null, provider, detail, null));
    }

    private static EntryOrigin origin(PreparedPlan.Entry entry, int position) {
        return new EntryOrigin(entry.input().source(), entry.rendererId(), position);
    }
}
