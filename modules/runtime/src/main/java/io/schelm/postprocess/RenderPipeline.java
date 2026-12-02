// SPDX-License-Identifier: Apache-2.0
package io.schelm.postprocess;

import io.schelm.artifact.*;
import io.schelm.renderer.RenderOutput;
import io.schelm.renderexec.ContributionLedger;
import io.schelm.renderexec.ContributionLedger.Origin;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Operations steps first, mandatory Schelm steps last; each in supplied order, then ledger order. */
public final class RenderPipeline {
    private RenderPipeline() {}
    public static final class ProcessingFailure extends IllegalArgumentException {
        private final String processorId;
        private final Origin origin;
        ProcessingFailure(String id, Origin origin, Throwable cause) {
            super("Postprocessor '" + id + "' at " + origin, cause);
            this.processorId = id; this.origin = origin;
        }
        public String processorId() { return processorId; }
        public Origin origin() { return origin; }
    }
    public static ArtifactSnapshot finish(RenderOutput rendered,
            List<ContributionProcessor.Step> operations, List<ContributionProcessor.Step> schelm) {
        var steps = new ArrayList<>(List.copyOf(operations));
        steps.addAll(List.copyOf(schelm));
        var ids = new HashSet<String>();
        for (var step : steps)
            if (!ids.add(step.id())) throw new IllegalArgumentException("Duplicate processor ID: " + step.id());
        var contributions = rendered.ledger().contributions();
        var transformations = new ArrayList<>(rendered.ledger().transformations());
        for (var step : steps) {
            var next = new ArrayList<ContributionLedger.Contribution>();
            for (var contribution : contributions) {
                try {
                    var changed = Objects.requireNonNull(step.processor().process(contribution.output(), contribution.origin()),
                            "Processor returned null content");
                    next.add(new ContributionLedger.Contribution(changed, contribution.origin()));
                    if (!changed.equals(contribution.output()))
                        transformations.add(new ContributionProcessor.Transformation(step.id(), contribution.origin()));
                } catch (RuntimeException | AssertionError | LinkageError failure) {
                    throw new ProcessingFailure(step.id(), contribution.origin(), failure);
                }
            }
            contributions = List.copyOf(next);
        }
        var ledger = new ContributionLedger(contributions, transformations);
        var snapshot = new ArtifactFinalizer().finish(ledger, rendered.assignments());
        ArtifactChecks.check(snapshot, rendered.checks()).requireValid();
        return snapshot;
    }
}
