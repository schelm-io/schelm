// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer;

import io.schelm.artifact.ArtifactChecks;
import io.schelm.artifact.ArtifactFinalizer.Assignment;
import io.schelm.renderexec.ContributionLedger;
import java.util.List;
import java.util.Objects;

/** Completed rendering plus deferred artifact/check policy. No successful checked snapshot yet. */
public record RenderOutput(ContributionLedger ledger, List<Assignment> assignments,
                           List<ArtifactChecks.Request<?>> checks) {
    public RenderOutput {
        Objects.requireNonNull(ledger);
        assignments = List.copyOf(assignments);
        checks = List.copyOf(checks);
    }
}
