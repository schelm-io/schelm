// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import io.schelm.renderplan.SourceIdentity;
import java.util.List;

/** Complete successful run, before bundling. No destinations or publication semantics. */
public record ContributionLedger(List<Contribution> contributions,
        List<io.schelm.postprocess.ContributionProcessor.Transformation> transformations) {
    public ContributionLedger { contributions = List.copyOf(contributions); transformations = List.copyOf(transformations); }

    /** Positions are zero-based: entry in plan, root call in entry, contribution in root. */
    public record Origin(SourceIdentity source, String rendererId, int entryPosition,
                         int rootPosition, String targetType, int contributionPosition) {}
    public record Contribution(ContributionContent output, Origin origin) {}
}
