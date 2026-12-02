// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer;

import io.schelm.artifact.*;
import io.schelm.renderexec.*;
import io.schelm.renderplan.*;
import io.schelm.targets.yaml.KubernetesDuplicateCheck;
import java.util.List;

/** Deferred output for compiled Package renderers with one YAML stream. */
public final class KubernetesArtifacts {
    private KubernetesArtifacts() {}
    public static RenderOutput single(String path, String yaml, KubernetesDuplicateCheck.Inputs inputs,
                                      PackageRenderContext context, String rendererType) {
        var artifact = context.rendererArtifact().toAbsolutePath();
        var source = new SourceIdentity(new InputRoot("package-renderer", artifact.getParent()),
                artifact.getFileName().toString(), artifact.toUri());
        var origin = new ContributionLedger.Origin(source, rendererType, 0, 0, rendererType, 0);
        var ledger = new ContributionLedger(List.of(new ContributionLedger.Contribution(
                new ContributionContent(yaml, "application/yaml"), origin)), List.of());
        return new RenderOutput(ledger, List.of(ArtifactFinalizer.Assignment.single(0, path)),
                List.of(new ArtifactChecks.Request<>(new KubernetesDuplicateCheck(), inputs)));
    }
}
