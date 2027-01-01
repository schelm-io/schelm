// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.artifact.ArtifactChecks;
import io.schelm.targets.yaml.KubernetesDuplicateCheck.AggregateDiagnostic;
import java.util.List;
import java.util.Map;

/** Selection context for a failed release render, retaining the original phase and check evidence. */
final class ReleaseRenderFailure extends RuntimeException {
    final String release;
    final String stage;
    final String member;
    final List<ReleaseArtifacts.Source> sources;
    final Map<ArtifactChecks.Finding, AggregateDiagnostic> targetDiagnostics;

    ReleaseRenderFailure(CheckoutRelease selection, String member, List<ReleaseArtifacts.Source> sources, Throwable cause) {
        this(selection, member, sources, Map.of(), cause);
    }

    ReleaseRenderFailure(CheckoutRelease selection, String member, List<ReleaseArtifacts.Source> sources,
                         Map<ArtifactChecks.Finding, AggregateDiagnostic> targetDiagnostics, Throwable cause) {
        super("Release rendering failed", cause);
        release = selection.registration().id();
        stage = selection.stage().getName();
        this.member = member;
        this.sources = List.copyOf(sources);
        this.targetDiagnostics = Map.copyOf(targetDiagnostics);
    }

    ReleaseArtifacts.Source sourceAt(int position) {
        return position >= 0 && position < sources.size() ? sources.get(position) : null;
    }
}
