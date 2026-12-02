// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets.yaml;

import io.schelm.artifact.Artifact;
import io.schelm.artifact.ArtifactChecks;
import io.schelm.artifact.ArtifactChecks.Finding;
import io.schelm.artifact.ArtifactChecks.Location;
import io.schelm.artifact.ArtifactChecks.Status;
import io.schelm.artifact.ArtifactSnapshot;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Examines final YAML only. No target classes, rendering, package loader or cluster discovery. */
public final class KubernetesDuplicateCheck implements ArtifactChecks.Check<KubernetesDuplicateCheck.Inputs> {
    public enum Scope { NAMESPACED, CLUSTER }
    public record GroupKind(String group, String kind) {
        public GroupKind { Objects.requireNonNull(group); Objects.requireNonNull(kind); }
    }
    /** Scopes are exhaustive for this invocation. Null defaultNamespace means unavailable. */
    public record Inputs(Map<GroupKind, Scope> scopes, String defaultNamespace) {
        public Inputs { scopes = Map.copyOf(scopes); }
        public static Inputs maintainedTargets(String defaultNamespace) {
            return new Inputs(Map.of(new GroupKind("apps", "Deployment"), Scope.NAMESPACED,
                    new GroupKind("kafka.strimzi.io", "KafkaTopic"), Scope.NAMESPACED), defaultNamespace);
        }
    }
    private record Identity(GroupKind type, String namespace, String name) {}
    @Override public List<Finding> check(ArtifactSnapshot snapshot, Inputs inputs) {
        var findings = new ArrayList<Finding>();
        var identities = new LinkedHashMap<Identity, List<Location>>();
        for (int artifactPosition = 0; artifactPosition < snapshot.artifacts().size(); artifactPosition++) {
            Artifact artifact = snapshot.artifacts().get(artifactPosition);
            var artifactLocation = new Location(artifactPosition, artifact.path(), null, artifact.origins());
            if (!YamlDocuments.supportedMediaType(artifact.mediaType())) {
                findings.add(finding(Status.UNCHECKABLE, "UNSUPPORTED_MEDIA_TYPE", "Expected application/yaml",
                        artifactLocation, null));
                continue;
            }
            List<YamlDocuments.Document> documents;
            try { documents = YamlDocuments.parse(artifact.content()); }
            catch (YamlDocuments.InvalidYaml exception) {
                // On a parse failure no precise member offset is known; keep all actual origins.
                findings.add(finding(exception.unsupported ? Status.UNCHECKABLE : Status.VIOLATION,
                        exception.unsupported ? "UNSUPPORTED_YAML" : "INVALID_YAML",
                        exception.unsupported ? "Unsupported Kubernetes YAML policy" : "Cannot parse Kubernetes YAML document",
                        new Location(artifactPosition, artifact.path(), exception.documentPosition, artifact.origins()), exception));
                continue;
            }
            if (documents.isEmpty()) findings.add(finding(Status.UNCHECKABLE, "NO_KUBERNETES_DOCUMENTS",
                    "YAML contains no resource documents", artifactLocation, null));
            for (int documentPosition = 0; documentPosition < documents.size(); documentPosition++) {
                var document = documents.get(documentPosition);
                var location = new Location(artifactPosition, artifact.path(), documentPosition,
                        artifact.originsAt(document.offset()));
                if (!(document.value() instanceof Map<?, ?> resource)) {
                    findings.add(finding(Status.UNCHECKABLE, "MISSING_IDENTITY", "Resource document must be a mapping", location, null));
                    continue;
                }
                String version = string(resource.get("apiVersion"));
                String kind = string(resource.get("kind"));
                if ("v1".equals(version) && "List".equals(kind)) {
                    findings.add(finding(Status.UNCHECKABLE, "UNSUPPORTED_LIST",
                            "Core v1/List envelopes are unsupported; items are not inspected", location, null));
                    continue;
                }
                Map<?, ?> metadata = resource.get("metadata") instanceof Map<?, ?> map ? map : Map.of();
                String name = string(metadata.get("name"));
                if (version == null || !version.matches("(?:[a-z0-9.-]+/)?[A-Za-z0-9]+") || kind == null || name == null) {
                    findings.add(finding(Status.UNCHECKABLE, "MISSING_IDENTITY",
                            "Nonblank string apiVersion, kind and metadata.name required; generateName is not an identity", location, null));
                    continue;
                }
                String group = version.contains("/") ? version.substring(0, version.indexOf('/')) : "";
                var type = new GroupKind(group, kind);
                Scope scope = inputs == null ? null : inputs.scopes().get(type);
                if (scope == null) {
                    findings.add(finding(Status.UNCHECKABLE, "MISSING_SCOPE", "No supplied scope for " + type, location, null));
                    continue;
                }
                String namespace = "";
                if (metadata.containsKey("namespace")) {
                    Object value = metadata.get("namespace");
                    if (!(value instanceof String text) || (!text.isEmpty() && text.isBlank())) {
                        findings.add(finding(Status.UNCHECKABLE, "INVALID_NAMESPACE", "metadata.namespace must be a string (empty means unspecified)", location, null));
                        continue;
                    }
                    namespace = text;
                }
                if (scope == Scope.NAMESPACED && namespace.isEmpty()) namespace = string(inputs.defaultNamespace());
                if (scope == Scope.NAMESPACED && namespace == null) {
                    findings.add(finding(Status.UNCHECKABLE, "MISSING_NAMESPACE", "Explicit namespace or caller defaultNamespace required", location, null));
                    continue;
                }
                if (scope == Scope.CLUSTER && !namespace.isEmpty()) {
                    findings.add(finding(Status.VIOLATION, "CLUSTER_NAMESPACE", "Cluster-scoped resource declares a namespace", location, null));
                    continue;
                }
                identities.computeIfAbsent(new Identity(type, namespace, name), ignored -> new ArrayList<>()).add(location);
            }
        }
        identities.forEach((identity, locations) -> {
            if (locations.size() > 1) findings.add(new Finding(Status.VIOLATION, "DUPLICATE_RESOURCE",
                    "Duplicate Kubernetes identity (group/kind/namespace/name; version ignored): " + identity, locations, null));
        });
        return List.copyOf(findings);
    }
    private static String string(Object value) {
        return value instanceof String string && !string.isBlank() ? string : null;
    }
    private static Finding finding(Status status, String code, String message, Location location, Throwable cause) {
        return new Finding(status, code, message, List.of(location), cause);
    }
}
