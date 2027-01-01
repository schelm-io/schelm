// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.artifact.Artifact;
import io.schelm.artifact.ArtifactChecks;
import io.schelm.artifact.ArtifactPath;
import io.schelm.artifact.ArtifactSnapshot;
import io.schelm.postprocess.ContributionProcessor.Transformation;
import io.schelm.targets.yaml.KubernetesDuplicateCheck;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Assembles finished member outputs with provenance indexed by the final artifact position. */
final class ReleaseArtifacts {
    record Source(String deploymentKey, String memberPath) {}
    record Checked(ArtifactSnapshot snapshot, List<Source> sources) {
        Checked { sources = List.copyOf(sources); }
    }

    private final List<Artifact> artifacts = new ArrayList<>();
    private final List<Transformation> transformations = new ArrayList<>();
    private final List<Source> sources = new ArrayList<>();
    private final Map<Integer, List<KubernetesDuplicateCheck.Inputs>> targetInputs = new LinkedHashMap<>();
    private final Map<String, List<String>> portableRoots = new LinkedHashMap<>();
    private Map<ArtifactChecks.Finding, KubernetesDuplicateCheck.AggregateDiagnostic> targetDiagnostics = Map.of();

    static void requirePortableRoot(String deploymentKey) {
        try {
            if (deploymentKey.equals(ArtifactPath.normalize(deploymentKey)) && !deploymentKey.contains("/")) return;
        } catch (IllegalArgumentException invalid) {
            throw new CheckoutProblem("Release member must name one portable output directory: " + deploymentKey, invalid);
        }
        throw new CheckoutProblem("Release member must name one portable output directory: " + deploymentKey);
    }

    /** Called inside the pair after all requests passed. Only exact host types can supply authority. */
    static List<KubernetesDuplicateCheck.Inputs> targetInputs(List<ArtifactChecks.Request<?>> requests) {
        var inputs = new ArrayList<KubernetesDuplicateCheck.Inputs>();
        for (var request : requests) {
            if (request.checker().getClass() == KubernetesDuplicateCheck.class && request.inputs() != null
                    && request.inputs().getClass() == KubernetesDuplicateCheck.Inputs.class) {
                var used = (KubernetesDuplicateCheck.Inputs) request.inputs();
                // A Package can supply erased map entries. Only the exact host scope types are evidence.
                var scopes = new LinkedHashMap<KubernetesDuplicateCheck.GroupKind, KubernetesDuplicateCheck.Scope>();
                for (Map.Entry<?, ?> entry : used.scopes().entrySet()) {
                    if (entry.getKey() instanceof KubernetesDuplicateCheck.GroupKind kind
                            && entry.getValue() instanceof KubernetesDuplicateCheck.Scope scope) scopes.put(kind, scope);
                }
                inputs.add(new KubernetesDuplicateCheck.Inputs(scopes, used.defaultNamespace()));
            }
        }
        return List.copyOf(inputs);
    }

    void add(String deploymentKey, ArtifactSnapshot checked, List<KubernetesDuplicateCheck.Inputs> inputs) {
        portableRoots.computeIfAbsent(ArtifactPath.conflictKey(deploymentKey), ignored -> new ArrayList<>()).add(deploymentKey);
        for (Artifact artifact : checked.artifacts()) {
            targetInputs.put(artifacts.size(), inputs);
            artifacts.add(new Artifact(deploymentKey + "/" + artifact.path(), artifact.mediaType(), artifact.content(),
                    artifact.origins(), artifact.originSpans()));
            sources.add(new Source(deploymentKey, artifact.path()));
        }
        transformations.addAll(checked.transformations());
    }

    Checked finish() {
        var snapshot = new ArtifactSnapshot(artifacts, transformations);
        var findings = new ArrayList<>(ArtifactChecks.destinations(snapshot));
        findings.addAll(rootConflicts(snapshot));
        var target = new KubernetesDuplicateCheck().aggregateReport(snapshot, new KubernetesDuplicateCheck.AggregateInputs(targetInputs));
        targetDiagnostics = target.diagnostics();
        findings.addAll(target.findings());
        new ArtifactChecks.Report(findings).requireValid();
        return new Checked(snapshot, sources);
    }

    List<Source> sources() { return List.copyOf(sources); }

    Map<ArtifactChecks.Finding, KubernetesDuplicateCheck.AggregateDiagnostic> targetDiagnostics() { return targetDiagnostics; }

    private List<ArtifactChecks.Finding> rootConflicts(ArtifactSnapshot snapshot) {
        var findings = new ArrayList<ArtifactChecks.Finding>();
        for (List<String> keys : portableRoots.values()) {
            if (keys.size() < 2) continue;
            var locations = new ArrayList<ArtifactChecks.Location>();
            for (int position = 0; position < sources.size(); position++) {
                if (keys.contains(sources.get(position).deploymentKey()))
                    locations.add(ArtifactChecks.Location.artifact(snapshot, position));
            }
            findings.add(new ArtifactChecks.Finding(ArtifactChecks.Status.VIOLATION, "RELEASE_ROOT_CONFLICT",
                    "Conflicting release member directories: " + String.join(", ", keys), locations, null));
        }
        return findings;
    }
}
