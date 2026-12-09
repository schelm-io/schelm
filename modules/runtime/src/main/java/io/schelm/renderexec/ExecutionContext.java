// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import io.schelm.renderplan.PreparedPlan;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Objects;

/** One synchronous entry execution; binding namespace is fresh, bound values retain identity. */
public final class ExecutionContext {
    private record Active(PreparedPlan.Entry entry, Map<String, Object> bindings,
                          Map<Integer, List<ContributionLedger.Contribution>> contributions) {}
    private Active active;
    private final RunValues shared;
    private final ExecutionFailure failure;
    private int roots;

    private Object invocationState;

    ExecutionContext(PreparedPlan.Entry entry, Map<String, Object> bindings, RunValues shared, ExecutionFailure failure) {
        this(entry, bindings, shared, failure, null);
    }

    ExecutionContext(PreparedPlan.Entry entry, Map<String, Object> bindings, RunValues shared, ExecutionFailure failure,
                     Object invocationState) {
        this.active = new Active(entry, bindings, new TreeMap<>());
        this.shared = shared;
        this.failure = failure;
        this.invocationState = invocationState;
    }
    /** Host-owned state of the whole render invocation, shared by all its entries; null when the host supplied none. */
    public Object invocationState() { requireOpen(); return invocationState; }
    public PreparedPlan.Entry entry() { requireOpen(); return active.entry(); }
    public RunValues shared() { requireOpen(); return shared; }
    public int entryPosition() { return shared.origin().position(); }
    public Map<String, Object> bindings() { requireOpen(); return active.bindings(); }
    public int nextRoot() { requireOpen(); return roots++; }

    /** Backends finish a root's complete output before appending. No target objects are retained. */
    public void contribute(int rootPosition, String targetType, List<ContributionContent> outputs) {
        requireOpen();
        var entry = active.entry();
        var contributions = active.contributions();
        if (rootPosition < 0 || rootPosition >= roots || contributions.containsKey(rootPosition))
            throw new IllegalArgumentException("Root must be allocated and contribute only once: " + rootPosition);
        Objects.requireNonNull(targetType, "targetType");
        List<ContributionContent> snapshot = List.copyOf(outputs);
        List<ContributionLedger.Contribution> completedRoot = new ArrayList<>();
        for (int i = 0; i < snapshot.size(); i++) {
            completedRoot.add(new ContributionLedger.Contribution(snapshot.get(i),
                new ContributionLedger.Origin(entry.input().source(), entry.rendererId(), entryPosition(),
                    rootPosition, targetType, i)));
        }
        contributions.put(rootPosition, List.copyOf(completedRoot));
    }

    /** The first recorded failure wins, even if authored code catches it and later fails again. */
    public RenderExecutionException fail(RenderExecutionException.Phase phase, Integer root,
                                         String targetType, Throwable cause) {
        requireOpen();
        return failure.record(phase, shared.origin(), root, targetType, cause);
    }
    List<ContributionLedger.Contribution> finish() {
        return active.contributions().values().stream().flatMap(List::stream).toList();
    }
    void close() {
        shared.close();
        active = null;
        invocationState = null;
    }
    private void requireOpen() { shared.requireActive(); }
}
