// SPDX-License-Identifier: Apache-2.0
package io.schelm.artifact;

import java.util.List;

/** Ordered immutable snapshot. Conflicts remain representable for independent checking. */
public record ArtifactSnapshot(List<Artifact> artifacts,
        List<io.schelm.postprocess.ContributionProcessor.Transformation> transformations) {
    public ArtifactSnapshot { artifacts = List.copyOf(artifacts); transformations = List.copyOf(transformations); }
}
