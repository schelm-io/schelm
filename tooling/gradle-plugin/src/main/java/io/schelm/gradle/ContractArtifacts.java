// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.ResolvedArtifact;
import org.gradle.api.artifacts.component.ModuleComponentIdentifier;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Match each explicit contract artifact against the actual compile and bundle selections. */
final class ContractArtifacts {
    private ContractArtifacts() {}

    record Artifact(String coordinate, List<String> types, File file) {}
    record Selection(Map<String, Artifact> required, Map<String, Artifact> offered) {
        List<File> requiredFiles() { return required.values().stream().map(Artifact::file).distinct().toList(); }
        Map<String, List<String>> declarations(Map<String, Artifact> artifacts) {
            var result = new LinkedHashMap<String, List<String>>();
            artifacts.forEach((id, artifact) -> {
                var fields = new java.util.ArrayList<>(List.of(artifact.coordinate(), artifact.file().getAbsolutePath()));
                fields.addAll(artifact.types());
                result.put(id, List.copyOf(fields));
            });
            return result;
        }
    }

    static Selection select(Project project, Map<String, Object> requires, Map<String, Object> provides,
                            Configuration bundled, Collection<Configuration> compileClasspaths) {
        if (requires.isEmpty() && provides.isEmpty()) return new Selection(Map.of(), Map.of());
        var bundledArtifacts = artifacts(bundled);
        var required = new LinkedHashMap<String, Artifact>();
        var offered = new LinkedHashMap<String, Artifact>();
        var originals = new LinkedHashMap<String, Set<ResolvedArtifact>>();
        requires.forEach((id, raw) -> {
            var artifact = match(id, raw, bundledArtifacts);
            var original = match(id, raw, originals.computeIfAbsent(artifact.coordinate(), coordinate -> mainArtifact(project, coordinate)));
            requireSameBytes(original, artifact, "bundle");
            boolean compiled = false;
            for (Configuration classpath : compileClasspaths) {
                Set<ResolvedArtifact> entries = artifacts(classpath);
                if (!entries.stream().anyMatch(a -> module(a).equals(module(artifact.coordinate())))) continue;
                var actual = match(id, raw, entries);
                requireSameBytes(original, actual, "compile classpath");
                compiled = true;
            }
            if (!compiled) throw new GradleException("No declared compile classpath selects " + artifact.coordinate());
            required.put(id, artifact);
        });
        provides.forEach((id, raw) -> {
            var artifact = match(id, raw, bundledArtifacts);
            var original = match(id, raw, originals.computeIfAbsent(artifact.coordinate(), coordinate -> mainArtifact(project, coordinate)));
            requireSameBytes(original, artifact, "Operations bundle");
            offered.put(id, artifact);
        });
        return new Selection(Map.copyOf(required), Map.copyOf(offered));
    }

    private static Set<ResolvedArtifact> mainArtifact(Project project, String coordinate) {
        Configuration detached = project.getConfigurations().detachedConfiguration(project.getDependencies().create(coordinate + "@jar"));
        detached.setTransitive(false);
        detached.getResolutionStrategy().deactivateDependencyLocking();
        return artifacts(detached);
    }

    private static void requireSameBytes(Artifact original, Artifact actual, String graph) {
        try {
            if (Files.mismatch(original.file().toPath(), actual.file().toPath()) >= 0)
                throw new GradleException("Shared contract " + graph + " differs from the original main JAR: " + original.coordinate());
        } catch (IOException failure) {
            throw new GradleException("Cannot verify original shared contract " + original.coordinate(), failure);
        }
    }

    private static Set<ResolvedArtifact> artifacts(Configuration configuration) {
        return configuration.getResolvedConfiguration().getResolvedArtifacts();
    }

    private static Artifact match(String id, Object raw, Set<ResolvedArtifact> artifacts) {
        if (!(raw instanceof Map<?, ?> fields) || !fields.keySet().equals(Set.of("artifact", "types"))
                || !(fields.get("artifact") instanceof String coordinate)
                || !(fields.get("types") instanceof List<?> anchors) || anchors.isEmpty()
                || anchors.stream().anyMatch(value -> !(value instanceof String)))
            throw new GradleException("Contract " + id + " needs one exact main-JAR artifact and its Class anchors");
        String[] parts = coordinate.split(":", -1);
        if (parts.length != 3 || !coordinate.matches("[A-Za-z0-9_]+(?:[.-][A-Za-z0-9_]+)*:[A-Za-z0-9_]+(?:[.+-][A-Za-z0-9_]+)*:[A-Za-z0-9_]+(?:[.+-][A-Za-z0-9_]+)*"))
            throw new GradleException("Contract " + id + " requires an exact group:artifact:version");
        var matches = artifacts.stream().filter(a -> module(a).equals(module(coordinate))).toList();
        if (matches.size() != 1)
            throw new GradleException("Contract " + id + " must resolve to one selected original JAR: " + coordinate);
        var selected = matches.getFirst();
        var identity = selected.getModuleVersion().getId();
        if (!parts[2].equals(identity.getVersion()) || !(selected.getId().getComponentIdentifier() instanceof ModuleComponentIdentifier)
                || selected.getClassifier() != null || !selected.getType().equals("jar") || !selected.getExtension().equals("jar")
                || !selected.getFile().getName().equals(parts[1] + "-" + parts[2] + ".jar"))
            throw new GradleException("Contract " + id + " selected a different coordinate or main-JAR variant: "
                    + coordinate + " / " + selected.getId());
        return new Artifact(coordinate, anchors.stream().map(String.class::cast).toList(), selected.getFile());
    }

    private static String module(ResolvedArtifact artifact) {
        var id = artifact.getModuleVersion().getId();
        return id.getGroup() + ":" + id.getName();
    }

    private static String module(String coordinate) { return coordinate.substring(0, coordinate.lastIndexOf(':')); }
}
