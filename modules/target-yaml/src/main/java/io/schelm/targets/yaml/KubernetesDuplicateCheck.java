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
import java.util.function.BiConsumer;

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
    /** Candidate authorities from the member checks, keyed by final artifact position. */
    public record AggregateInputs(Map<Integer, List<Inputs>> byArtifactPosition) {
        public AggregateInputs {
            var detached = new LinkedHashMap<Integer, List<Inputs>>();
            byArtifactPosition.forEach((position, inputs) -> detached.put(position, List.copyOf(inputs)));
            byArtifactPosition = Map.copyOf(detached);
        }
    }

    /** Facts safe to select for display, computed only by the aggregate target check. */
    public sealed interface AggregateDiagnostic permits DuplicateIdentity, FallbackNamespaces {}
    public record DuplicateIdentity(String group, String kind, String namespace, String name)
            implements AggregateDiagnostic {
        public DuplicateIdentity {
            group = boundedFact(group);
            kind = boundedFact(kind);
            namespace = boundedFact(namespace);
            name = boundedFact(name);
        }
    }
    /** Values correspond to the first and second locations of the same finding. */
    public record FallbackNamespaces(String first, String second) implements AggregateDiagnostic {
        public FallbackNamespaces {
            first = boundedFact(first);
            second = boundedFact(second);
        }
    }
    public record AggregateReport(List<Finding> findings, Map<Finding, AggregateDiagnostic> diagnostics) {
        public AggregateReport {
            findings = List.copyOf(findings);
            diagnostics = Map.copyOf(diagnostics);
        }
    }

    private record Identity(GroupKind type, String namespace, String name) {}
    private record Resource(Identity identity, Scope scope, boolean usesFallback, Location location) {}

    @Override public List<Finding> check(ArtifactSnapshot snapshot, Inputs inputs) {
        var findings = new ArrayList<Finding>();
        var resources = new ArrayList<Resource>();
        for (int position = 0; position < snapshot.artifacts().size(); position++) {
            Artifact artifact = snapshot.artifacts().get(position);
            if (!YamlDocuments.supportedMediaType(artifact.mediaType())) {
                findings.add(finding(Status.UNCHECKABLE, "UNSUPPORTED_MEDIA_TYPE", "Expected application/yaml",
                        Location.artifact(snapshot, position), null));
                continue;
            }
            extract(artifact, position, inputs, findings, resources);
        }
        duplicates(resources, findings, (finding, identity) -> {});
        return List.copyOf(findings);
    }

    /** Compare Kubernetes resources across final YAML artifacts. Other media remain destination-checked by the host. */
    public List<Finding> checkAggregate(ArtifactSnapshot snapshot, AggregateInputs inputs) {
        return aggregateReport(snapshot, inputs).findings();
    }

    public AggregateReport aggregateReport(ArtifactSnapshot snapshot, AggregateInputs inputs) {
        var findings = new ArrayList<Finding>();
        var resources = new ArrayList<Resource>();
        for (int position = 0; position < snapshot.artifacts().size(); position++) {
            Artifact artifact = snapshot.artifacts().get(position);
            if (!YamlDocuments.supportedMediaType(artifact.mediaType())) continue;
            var authorities = inputs.byArtifactPosition().getOrDefault(position, List.of());
            if (authorities.size() != 1) {
                findings.add(finding(Status.UNCHECKABLE, "TARGET_AUTHORITY",
                        authorities.isEmpty() ? "No successful Kubernetes check authority for artifact"
                                : "Multiple Kubernetes check authorities for artifact",
                        Location.artifact(snapshot, position), null));
                continue;
            }
            extract(artifact, position, authorities.getFirst(), findings, resources);
        }
        var diagnostics = new LinkedHashMap<Finding, AggregateDiagnostic>();
        compareContexts(resources, findings, diagnostics);
        if (findings.isEmpty()) duplicates(resources, findings, (finding, identity) -> diagnostics.put(finding,
                new DuplicateIdentity(identity.type().group(), identity.type().kind(), identity.namespace(), identity.name())));
        return new AggregateReport(findings, diagnostics);
    }

    private static void compareContexts(List<Resource> resources, List<Finding> findings,
                                        Map<Finding, AggregateDiagnostic> diagnostics) {
        var scopes = new LinkedHashMap<GroupKind, Resource>();
        Resource firstFallback = null;
        for (Resource resource : resources) {
            GroupKind kind = resource.identity().type();
            Resource prior = scopes.putIfAbsent(kind, resource);
            if (prior != null && prior.scope() != resource.scope()) {
                findings.add(new Finding(Status.UNCHECKABLE, "CONFLICTING_SCOPE",
                        "Conflicting Kubernetes scopes for " + kind + ": " + prior.scope() + " and " + resource.scope(),
                        List.of(prior.location(), resource.location()), null));
            }
            if (!resource.usesFallback()) continue;
            if (firstFallback == null) firstFallback = resource;
            else if (!firstFallback.identity().namespace().equals(resource.identity().namespace())) {
                var namespaces = new FallbackNamespaces(firstFallback.identity().namespace(), resource.identity().namespace());
                var finding = new Finding(Status.VIOLATION, "CONFLICTING_DEFAULT_NAMESPACE",
                        "Implicit Kubernetes namespaces differ: " + displayNamespace(namespaces.first())
                                + " and " + displayNamespace(namespaces.second())
                                + ". Align the defaults or supply explicit namespaces.",
                        List.of(firstFallback.location(), resource.location()), null);
                findings.add(finding);
                diagnostics.put(finding, namespaces);
            }
        }
    }

    private static String boundedFact(String value) {
        if (value.length() <= 253) return value;
        int end = Character.isHighSurrogate(value.charAt(252)) ? 252 : 253;
        return value.substring(0, end) + "…";
    }

    private static String displayNamespace(String value) {
        return "'" + value.replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]", "?") + "'";
    }

    private static void extract(Artifact artifact, int artifactPosition, Inputs inputs,
                                List<Finding> findings, List<Resource> resources) {
        var artifactLocation = new Location(artifactPosition, artifact.path(), null, artifact.origins());
        List<YamlDocuments.Document> documents;
        try { documents = YamlDocuments.parse(artifact.content()); }
        catch (YamlDocuments.InvalidYaml exception) {
            // On a parse failure no precise member offset is known; keep all actual origins.
            findings.add(finding(exception.unsupported ? Status.UNCHECKABLE : Status.VIOLATION,
                    exception.unsupported ? "UNSUPPORTED_YAML" : "INVALID_YAML",
                    exception.unsupported ? "Unsupported Kubernetes YAML policy" : "Cannot parse Kubernetes YAML document",
                    new Location(artifactPosition, artifact.path(), exception.documentPosition, artifact.origins()), exception));
            return;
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
            boolean usesFallback = scope == Scope.NAMESPACED && namespace.isEmpty();
            if (usesFallback) namespace = string(inputs.defaultNamespace());
            if (scope == Scope.NAMESPACED && namespace == null) {
                findings.add(finding(Status.UNCHECKABLE, "MISSING_NAMESPACE", "Explicit namespace or caller defaultNamespace required", location, null));
                continue;
            }
            if (scope == Scope.CLUSTER && !namespace.isEmpty()) {
                findings.add(finding(Status.VIOLATION, "CLUSTER_NAMESPACE", "Cluster-scoped resource declares a namespace", location, null));
                continue;
            }
            resources.add(new Resource(new Identity(type, namespace, name), scope, usesFallback, location));
        }
    }

    private static void duplicates(List<Resource> resources, List<Finding> findings, BiConsumer<Finding, Identity> describe) {
        var identities = new LinkedHashMap<Identity, List<Location>>();
        for (Resource resource : resources) {
            identities.computeIfAbsent(resource.identity(), ignored -> new ArrayList<>()).add(resource.location());
        }
        identities.forEach((identity, locations) -> {
            if (locations.size() < 2) return;
            var finding = new Finding(Status.VIOLATION, "DUPLICATE_RESOURCE",
                    "Duplicate Kubernetes identity (group/kind/namespace/name; version ignored): " + identity, locations, null);
            findings.add(finding);
            describe.accept(finding, identity);
        });
    }

    private static String string(Object value) {
        return value instanceof String string && !string.isBlank() ? string : null;
    }
    private static Finding finding(Status status, String code, String message, Location location, Throwable cause) {
        return new Finding(status, code, message, List.of(location), cause);
    }
}
