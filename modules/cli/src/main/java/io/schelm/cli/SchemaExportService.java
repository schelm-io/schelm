// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.targets.yaml.ManifestYaml;
import io.schelm.artifact.Artifact;
import io.schelm.artifact.ArtifactPublisher;
import io.schelm.artifact.ArtifactSnapshot;
import io.schelm.distribution.PackagedSchemas;
import io.schelm.runtime.OperationsModels;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Exports original authoring resources and local associations from the selected deployment plan. */
public final class SchemaExportService {
    void export(CheckoutDeployment deployment) throws IOException {
        Path output = deployment.schemaDirectory();
        GitOpsRenderer.stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            var protectedPaths = deployment.protectedInputs();
            protectedPaths.addAll(deployment.neighbors());
            RenderOutputPolicy.protectPaths(deployment.checkout(), output, protectedPaths);
            return null;
        });
        var resolved = GitOpsRenderer.stage(OperationFailure.Stage.LOCK, deployment::cached);
        var hostSchemas = new TreeMap<String, byte[]>();
        for (var schema : List.of(GitOpsDescriptor.class, OperationsProject.class)) {
            String name = schema.getName() + ".schema.json";
            hostSchemas.put(name, PackagedSchemas.trusted(schema, name));
        }
        var operator = resolved.operator().descriptor().schema().getRoots().getEnvironment();
        var application = resolved.application().descriptor();
        var plan = GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES,
                () -> new OperationsFilePlan(deployment, resolved.operator().descriptor()));
        String environmentBody = plan.environmentBody();
        var files = new TreeMap<String, String>();
        var physical = new LinkedHashMap<Path, String>();
        var patterns = new TreeMap<String, String>();
        var models = deployment.deployment().getModels();
        associate(deployment, files, physical, models.getApplication(), application.applicationType() + ".schema.json");
        for (var entry : models.getInputs().entrySet()) {
            var declaration = application.inputs().get(entry.getKey());
            if (declaration == null) throw new IllegalArgumentException("Unknown models.inputs entry: " + entry.getKey());
            associate(deployment, files, physical, entry.getValue(), declaration.getType() + ".schema.json");
        }
        String assignmentBody = "io.schelm.api.FactAssignments.builder-body.schema.json";
        for (var path : models.getFactAssignments().values()) associate(deployment, files, physical, path, assignmentBody);
        boolean overlays = GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES, () -> {
            boolean selectedOverlay = false;
            var stages = deployment.project().getStages().keySet();
            if (stages.isEmpty()) {
                patterns.put("environments/*.yaml", environmentBody);
                associateOperations(deployment, files, physical, plan.defaultFragmentSchemas());
            }
            for (String name : stages) {
                var stage = plan.select(name);
                selectedOverlay |= stage.sources().overlay() != null;
                associateOperations(deployment, files, physical, stage.schemas());
            }
            return selectedOverlay;
        });
        if (!operator.getSchemas().contains(environmentBody))
            throw new IllegalArgumentException("Operator root must declare its generated keyed body schema: " + environmentBody);
        if (overlays) OperationsModels.verifyOverlay(resolved.application(), resolved.operator());
        var snapshot = PackagedSchemas.extract(resolved, hostSchemas, overlays);
        var artifacts = new ArrayList<>(snapshot.artifacts());
        String associations = ManifestYaml.dump(new TreeMap<>(Map.of("files", files, "patterns", patterns)));
        artifacts.add(new Artifact("associations.yaml", "application/yaml", associations, List.of()));
        if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException("Schema export interrupted");
        ArtifactPublisher publisher;
        try { publisher = new ArtifactPublisher(output); }
        catch (Exception failure) { throw new OperationFailure(OperationFailure.Stage.OUTPUT_PREPARATION, failure); }
        try { publisher.publish(new ArtifactSnapshot(artifacts, snapshot.transformations()), List.of()); }
        catch (ArtifactPublisher.FatalPublicationException failure) { throw failure; }
        catch (Exception failure) { throw new OperationFailure(OperationFailure.Stage.OUTPUT, failure); }
    }

    private static void associateOperations(CheckoutDeployment deployment, Map<String, String> files,
                                            Map<Path, String> physical, Map<Path, String> associations) throws IOException {
        for (var association : associations.entrySet())
            associate(deployment, files, physical, deployment.checkout().relativize(association.getKey()).toString(), association.getValue());
    }

    private static void associate(CheckoutDeployment deployment, Map<String, String> files, Map<Path, String> physical, String value, String schema) throws IOException {
        if (!value.endsWith(".yaml") && !value.endsWith(".yml") && !value.endsWith(".json")) return;
        var path = deployment.local(value);
        String relative = deployment.checkout().relativize(path).toString().replace(java.io.File.separatorChar, '/');
        Path real = RenderOutputPolicy.resolvedPath(path);
        String previous = physical.putIfAbsent(real, schema);
        if (previous != null && !previous.equals(schema))
            throw new IllegalArgumentException("Conflicting authoring schemas for " + relative);
        if (previous == null && Files.exists(real)) {
            for (var entry : physical.entrySet()) {
                if (!schema.equals(entry.getValue()) && Files.exists(entry.getKey())
                        && Files.isSameFile(real, entry.getKey()))
                    throw new IllegalArgumentException("Conflicting authoring schemas for " + relative);
            }
        }
        files.put(relative, schema);
    }
}
