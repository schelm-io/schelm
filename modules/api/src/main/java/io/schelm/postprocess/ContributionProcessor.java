// SPDX-License-Identifier: Apache-2.0
package io.schelm.postprocess;

import io.schelm.renderexec.ContributionContent;
import io.schelm.renderexec.ContributionLedger.Origin;
import java.util.Objects;

/** Trusted synchronous transformation of finished content; no Model or target mutation seam. */
@FunctionalInterface
public interface ContributionProcessor {
    ContributionContent process(ContributionContent content, Origin origin);

    record Step(String id, ContributionProcessor processor) {
        public Step {
            if (Objects.requireNonNull(id).isBlank()) throw new IllegalArgumentException("Blank processor ID");
            Objects.requireNonNull(processor);
        }
    }
    /** Actual changed contribution, without inferred source positions or stale output spans. */
    record Transformation(String processorId, Origin origin) {}
}
