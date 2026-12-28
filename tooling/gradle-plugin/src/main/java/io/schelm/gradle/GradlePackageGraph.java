// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import groovy.json.JsonOutput;
import org.gradle.api.GradleException;
import org.gradle.api.artifacts.*;
import org.gradle.api.artifacts.component.ComponentIdentifier;
import org.gradle.api.artifacts.component.ModuleComponentIdentifier;
import org.gradle.api.artifacts.component.ModuleComponentSelector;
import org.gradle.api.artifacts.component.ProjectComponentSelector;
import org.gradle.api.artifacts.component.ProjectComponentIdentifier;
import org.gradle.api.artifacts.dsl.DependencyHandler;
import org.gradle.api.artifacts.result.*;
import org.gradle.maven.MavenModule;
import org.gradle.maven.MavenPomArtifact;
import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Narrow adapter from actual Gradle resolution to the existing producer-only SBOM evidence. */
final class GradlePackageGraph {
    private GradlePackageGraph() {}

    static List<File> selected(Configuration bundled, Configuration runtime, List<File> contracts) {
        Map<String, ResolvedArtifact> provided = new HashMap<>();
        for (var artifact : runtime.getResolvedConfiguration().getResolvedArtifacts()) {
            var id = artifact.getModuleVersion().getId();
            String module = id.getGroup() + ":" + id.getName();
            var previous = provided.putIfAbsent(module, artifact);
            if (previous != null) {
                if (!previous.getModuleVersion().getId().getVersion().equals(id.getVersion()))
                    throw new GradleException("Conflicting provided versions for " + module);
                if (!sameArtifact(previous, artifact))
                    throw new GradleException("Unsupported SBOM dependency evidence: multiple selected artifacts for provided " + module);
            }
        }
        Set<File> resolved = new HashSet<>();
        Set<File> selected = new HashSet<>();
        for (var artifact : bundled.getResolvedConfiguration().getResolvedArtifacts()) {
            resolved.add(artifact.getFile());
            var id = artifact.getModuleVersion().getId();
            String module = id.getGroup() + ":" + id.getName();
            var supplied = provided.get(module);
            if (supplied != null && !supplied.getModuleVersion().getId().getVersion().equals(id.getVersion()))
                throw new GradleException("Bundled dependency " + module + ":" + id.getVersion() + " disagrees with provided " + supplied.getModuleVersion().getId().getVersion());
            if (supplied != null && !sameArtifact(supplied, artifact))
                throw new GradleException("Provided artifact differs from bundled selection (classifier/type/extension/artifact): " + module);
            if (supplied == null) selected.add(artifact.getFile());
        }
        for (File file : bundled.getFiles()) if (!resolved.contains(file)) selected.add(file);
        if (!selected.containsAll(contracts))
            throw new GradleException("Shared contract artifacts must be distinct from Engine-provided artifacts");
        selected.removeAll(contracts);
        Set<String> names = new HashSet<>();
        for (File file : selected)
            if (!file.getName().matches("[A-Za-z0-9][A-Za-z0-9._+-]*\\.jar") || !names.add(file.getName().toLowerCase(Locale.ROOT)))
                throw new GradleException("Ambiguous or unsupported bundled JAR filename: " + file);
        return selected.stream().sorted(Comparator.comparing(File::getName)).toList();
    }

    static Set<File> targetArtifacts(Configuration declarations, Configuration bundled, List<File> selected, File ownJar) {
        Set<File> targets = new HashSet<>();
        if (ownJar != null) {
            if (!selected.contains(ownJar))
                throw new GradleException("The selected own target JAR must be a bundled member: " + ownJar);
            targets.add(ownJar);
        }
        if (declarations.getDependencies().isEmpty()) return targets;
        var root = bundled.getIncoming().getResolutionResult().getRootComponent().get();
        String buildPath = ((ProjectComponentIdentifier) root.getId()).getBuild().getBuildPath();
        var artifacts = bundled.getResolvedConfiguration().getResolvedArtifacts();
        for (var declaration : declarations.getDependencies()) {
            Set<ComponentIdentifier> components = new HashSet<>();
            for (var edge : root.getDependencies()) {
                if (!edge.isConstraint() && requested(declaration, edge, buildPath))
                    components.add(resolved(edge).getSelected().getId());
            }
            var matches = artifacts.stream()
                .filter(artifact -> components.contains(artifact.getId().getComponentIdentifier()))
                .map(ResolvedArtifact::getFile).distinct().toList();
            if (components.size() != 1 || matches.size() != 1 || !selected.contains(matches.getFirst()))
                throw new GradleException("Target library must resolve to one original bundled JAR: " + declaration
                    + "; resolved components: " + components + "; resolved files: " + matches);
            targets.add(matches.getFirst());
        }
        return targets;
    }

    private static boolean requested(Dependency declaration, DependencyResult edge, String buildPath) {
        return switch (edge.getRequested()) {
            case ProjectComponentSelector project -> declaration instanceof ProjectDependency dependency
                && project.getBuildPath().equals(buildPath) && project.getProjectPath().equals(dependency.getPath());
            case ModuleComponentSelector module -> declaration instanceof ExternalModuleDependency dependency
                && module.getGroup().equals(dependency.getGroup()) && module.getModule().equals(dependency.getName())
                && sameVersionRequest(module.getVersionConstraint(), dependency.getVersionConstraint());
            default -> false;
        };
    }

    private static boolean sameVersionRequest(VersionConstraint first, VersionConstraint second) {
        return first.getRequiredVersion().equals(second.getRequiredVersion())
            && first.getPreferredVersion().equals(second.getPreferredVersion())
            && first.getStrictVersion().equals(second.getStrictVersion())
            && first.getRejectedVersions().equals(second.getRejectedVersions());
    }

    private static boolean sameArtifact(ResolvedArtifact first, ResolvedArtifact second) {
        // Artifact identity uses public resolver fields and the actual selected
        // file. Variant-context equality is checked independently below before
        // any evidence/descriptor/ZIP can be emitted (even for the same JAR).
        return first.getId().getComponentIdentifier().equals(second.getId().getComponentIdentifier()) &&
            first.getName().equals(second.getName()) && first.getFile().equals(second.getFile()) &&
            Objects.equals(first.getClassifier(), second.getClassifier()) && first.getType().equals(second.getType()) &&
            first.getExtension().equals(second.getExtension());
    }

    static Map<String, Object> identity(String group, String name, String version, String classifier, String type) {
        String suffix = classifier == null || classifier.isEmpty() ? "" : "classifier=" + encode(classifier);
        if (!type.equals("jar")) suffix += (suffix.isEmpty() ? "" : "&") + "type=" + encode(type);
        return Map.of("group", group, "name", name, "version", version,
            "purl", "pkg:maven/" + encode(group) + "/" + encode(name) + "@" + encode(version) + (suffix.isEmpty() ? "" : "?" + suffix));
    }

    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20"); }

    static String evidence(List<Configuration> configurations, DependencyHandler dependencies, List<File> selected, List<File> contracts,
                           Map<String, Object> subject, File ownJar, Map<String, Object> ownIdentity) {
        Map<String, Map<String, Object>> nodes = new TreeMap<>();
        Map<String, Set<String>> edges = new TreeMap<>();
        Set<String> roots = new TreeSet<>(), ownRoots = new TreeSet<>();
        Set<File> byFile = new HashSet<>();
        Set<ComponentIdentifier> pomComponents = new HashSet<>();
        Map<ComponentIdentifier, Set<List<String>>> componentArtifacts = new HashMap<>();
        Map<ComponentIdentifier, String> variants = new HashMap<>();
        for (var configuration : configurations) for (var artifact : configuration.getResolvedConfiguration().getResolvedArtifacts())
            componentArtifacts.computeIfAbsent(artifact.getId().getComponentIdentifier(), ignored -> new HashSet<>())
                .add(List.of(artifact.getName(), Objects.toString(artifact.getClassifier(), ""), artifact.getType(),
                    artifact.getExtension(), artifact.getFile().getAbsolutePath()));
        for (var entry : componentArtifacts.entrySet()) if (entry.getValue().size() != 1)
            throw new GradleException("Unsupported SBOM dependency evidence: multiple selected artifacts for " + entry.getKey());
        for (Configuration configuration : configurations) {
            Map<ComponentIdentifier, Set<String>> mapping = new HashMap<>();
            for (var artifact : configuration.getResolvedConfiguration().getResolvedArtifacts()) {
                var id = artifact.getModuleVersion().getId();
                boolean included = selected.contains(artifact.getFile());
                String ref = included ? "lib/" + artifact.getFile().getName() :
                    "provided:" + id.getGroup() + ":" + id.getName() + ":" + id.getVersion() + ":" +
                        Objects.toString(artifact.getClassifier(), "") + ":" + artifact.getType() + ":" + artifact.getExtension();
                var node = nodes.computeIfAbsent(ref, ignored -> {
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("ref", ref); result.put("location", included ? ref : null);
                    result.put("file", included ? artifact.getFile().getAbsolutePath() : null);
                    result.put("identity", identity(id.getGroup(), id.getName(), id.getVersion(), artifact.getClassifier(), artifact.getType()));
                    result.put("pom", null); result.put("suppliedBy", new TreeSet<String>());
                    return result;
                });
                if (!included) {
                    @SuppressWarnings("unchecked") Set<String> providers = (Set<String>) node.get("suppliedBy");
                    if (configuration.getName().equals("providedRuntime")) providers.add("runtime");
                    if (contracts.contains(artifact.getFile())) providers.add("shared contract");
                }
                byFile.add(artifact.getFile());
                var component = artifact.getId().getComponentIdentifier();
                mapping.computeIfAbsent(component, ignored -> new TreeSet<>()).add(ref);
                if (component instanceof ModuleComponentIdentifier) pomComponents.add(component);
            }
            var resolution = configuration.getIncoming().getResolutionResult();
            var root = resolution.getRootComponent().get();
            for (var component : resolution.getAllComponents()) {
                if (component.getId().equals(root.getId())) continue;
                if (component.getVariants().size() != 1)
                    throw new GradleException("Unsupported SBOM dependency evidence: multiple selected variants for " + component.getId());
                var variant = component.getVariants().getFirst();
                var attributes = new TreeMap<String, String>();
                for (var attribute : variant.getAttributes().keySet())
                    attributes.put(attribute.getName(), Objects.toString(variant.getAttributes().getAttribute(attribute)));
                String signature = variant.getDisplayName() + attributes + variant.getCapabilities().stream()
                    .map(c -> c.getGroup() + ":" + c.getName() + ":" + c.getVersion()).sorted().toList();
                String previous = variants.putIfAbsent(component.getId(), signature);
                if (previous != null && !previous.equals(signature))
                    throw new GradleException("Unsupported SBOM dependency evidence: distinct selected variants across configurations for " + component.getId());
                if (mapping.getOrDefault(component.getId(), Set.of()).isEmpty() && reachesArtifact(component, mapping, new HashSet<>()))
                    throw new GradleException("Unsupported SBOM dependency evidence: runtime path through artifactless component " + component.getId());
            }
            for (var dependency : root.getDependencies()) {
                var resolved = resolved(dependency);
                if (resolved.isConstraint()) continue;
                var refs = mapping.getOrDefault(resolved.getSelected().getId(), Set.of());
                roots.addAll(refs);
                if (configuration.getName().equals("bundled")) ownRoots.addAll(refs);
            }
            for (var component : resolution.getAllComponents()) {
                var parents = mapping.getOrDefault(component.getId(), Set.of());
                if (parents.isEmpty()) continue;
                Set<String> children = new TreeSet<>();
                for (var dependency : component.getDependencies()) {
                    var resolved = resolved(dependency);
                    if (!resolved.isConstraint()) children.addAll(mapping.getOrDefault(resolved.getSelected().getId(), Set.of()));
                }
                for (String ref : parents) edges.computeIfAbsent(ref, ignored -> new TreeSet<>()).addAll(children);
            }
        }
        if (!pomComponents.isEmpty()) {
            var query = dependencies.createArtifactResolutionQuery().forComponents(pomComponents)
                .withArtifacts(MavenModule.class, MavenPomArtifact.class).execute();
            for (var component : query.getResolvedComponents()) {
                var poms = component.getArtifacts(MavenPomArtifact.class).stream().filter(a -> a instanceof ResolvedArtifactResult).toList();
                if (poms.size() != 1) continue;
                var id = (ModuleComponentIdentifier) component.getId();
                for (var node : nodes.values()) {
                    var identity = (Map<?, ?>) node.get("identity");
                    if (identity.get("group").equals(id.getGroup()) && identity.get("name").equals(id.getModule()) && identity.get("version").equals(id.getVersion()))
                        node.put("pom", ((ResolvedArtifactResult) poms.getFirst()).getFile().getAbsolutePath());
                }
            }
        }
        for (File file : selected) if (!byFile.contains(file)) {
            String ref = "lib/" + file.getName();
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("ref", ref); node.put("location", ref); node.put("file", file.getAbsolutePath());
            node.put("identity", file.equals(ownJar) ? ownIdentity : null); node.put("pom", null); node.put("suppliedBy", List.of());
            nodes.put(ref, node); roots.add(ref);
            if (file.equals(ownJar)) edges.put(ref, ownRoots);
        }
        return JsonOutput.toJson(Map.of("subject", subject, "artifacts", new ArrayList<>(nodes.values()), "roots", roots,
            "dependencies", edges.entrySet().stream().map(e -> Map.of("ref", e.getKey(), "dependsOn", e.getValue())).toList()));
    }

    private static ResolvedDependencyResult resolved(DependencyResult dependency) {
        if (!(dependency instanceof ResolvedDependencyResult result)) throw new GradleException("Unresolved SBOM dependency: " + dependency);
        return result;
    }

    private static boolean reachesArtifact(ResolvedComponentResult component, Map<ComponentIdentifier, Set<String>> mapping, Set<ComponentIdentifier> visited) {
        if (!mapping.getOrDefault(component.getId(), Set.of()).isEmpty()) return true;
        if (!visited.add(component.getId())) return false;
        for (var dependency : component.getDependencies()) {
            var resolved = resolved(dependency);
            if (!resolved.isConstraint() && reachesArtifact(resolved.getSelected(), mapping, new HashSet<>(visited))) return true;
        }
        return false;
    }
}
