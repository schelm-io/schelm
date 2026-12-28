// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.targets.yaml.ManifestYaml;
import io.schelm.artifact.Artifact;
import io.schelm.artifact.ArtifactPublisher;
import io.schelm.artifact.ArtifactSnapshot;
import io.schelm.distribution.PackagedSchemas;
import io.schelm.distribution.PreparedProduct;
import io.schelm.runtime.OperationsModels;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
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
        var application = resolved.application().descriptor();
        var plan = GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES,
                () -> new OperationsFilePlan(deployment, resolved.operator().descriptor()));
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
        boolean overlays = associateOperations(deployment, plan, files, physical, patterns);
        checkEnvironmentBody(resolved.operator(), plan);
        if (overlays) OperationsModels.verifyOverlay(resolved.operator());
        publish(output, PackagedSchemas.extract(resolved, hostSchemas(), overlays), files, patterns, false);
    }

    record OperationsExport(ArtifactSnapshot resources, Map<String, String> files, Map<String, String> patterns) {}

    OperationsExport operations(CheckoutDeployment deployment, PreparedProduct operator, OperationsFilePlan plan)
            throws IOException {
        var files = new TreeMap<String, String>();
        var physical = new LinkedHashMap<Path, String>();
        var patterns = new TreeMap<String, String>();
        var projectSource = deployment.projectFile();
        if (projectSource == null) associate(deployment, files, physical, relative(deployment, deployment.descriptor()),
                GitOpsDescriptor.class.getName() + ".schema.json");
        else associate(deployment, files, physical, relative(deployment, projectSource),
                OperationsProject.class.getName() + ".schema.json");

        boolean overlays = associateOperations(deployment, plan, files, physical, patterns);
        checkEnvironmentBody(operator, plan);
        if (overlays) OperationsModels.verifyOverlay(operator);
        return new OperationsExport(PackagedSchemas.extractOperations(operator, hostSchemas(), overlays), files, patterns);
    }

    private static final String OPERATIONS_MARKER = ".schelm-operations";
    private static final String OPERATIONS_OWNER = "ScHelm Operations schema output\n";

    void publishOperations(CheckoutDeployment deployment, OperationsExport export) throws IOException {
        Path output = deployment.operationsSchemaDirectory();
        GitOpsRenderer.stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            var protectedPaths = deployment.protectedInputs();
            protectedPaths.addAll(deployment.neighbors());
            protectedPaths.add(deployment.schemaDirectory());
            var render = deployment.deployment().getRender();
            if (render != null && render.getOutput() != null) protectedPaths.add(deployment.local(render.getOutput()));
            RenderOutputPolicy.protectPaths(deployment.checkout(), output, protectedPaths);
            if (Files.exists(output, LinkOption.NOFOLLOW_LINKS)) {
                Path marker = output.resolve(OPERATIONS_MARKER);
                if (!Files.isDirectory(output, LinkOption.NOFOLLOW_LINKS)
                        || !Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)
                        || Files.size(marker) != OPERATIONS_OWNER.length()
                        || !Files.readString(marker).equals(OPERATIONS_OWNER))
                    throw new WorkbenchProblem("The ops-schemas directory is already in use");
            }
            return null;
        });
        publish(output, export.resources(), export.files(), export.patterns(), true);
    }

    static String relative(CheckoutDeployment deployment, Path path) {
        return deployment.checkout().relativize(path).toString().replace(java.io.File.separatorChar, '/');
    }

    private static Map<String, byte[]> hostSchemas() {
        var schemas = new TreeMap<String, byte[]>();
        for (var schema : List.of(GitOpsDescriptor.class, OperationsProject.class)) {
            String name = schema.getName() + ".schema.json";
            schemas.put(name, PackagedSchemas.trusted(schema, name));
        }
        return schemas;
    }

    private static boolean associateOperations(CheckoutDeployment deployment, OperationsFilePlan plan,
                                               Map<String, String> files, Map<Path, String> physical,
                                               Map<String, String> patterns) {
        return GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES, () -> {
            boolean overlays = false;
            var stages = deployment.project().getStages().keySet();
            if (stages.isEmpty()) {
                patterns.put("environments/*.yaml", plan.environmentBody());
                associateOperations(deployment, files, physical, plan.defaultFragmentSchemas());
            }
            for (String name : stages) {
                var stage = plan.select(name);
                overlays |= stage.sources().overlay() != null;
                associateOperations(deployment, files, physical, stage.schemas());
            }
            return overlays;
        });
    }

    private static void checkEnvironmentBody(PreparedProduct operator, OperationsFilePlan plan) {
        if (!operator.descriptor().schema().getRoots().getEnvironment().getSchemas().contains(plan.environmentBody()))
            throw new IllegalArgumentException("Operator root must declare its generated keyed body schema: " + plan.environmentBody());
    }

    private static void publish(Path output, ArtifactSnapshot snapshot, Map<String, String> files,
                                Map<String, String> patterns, boolean operations) throws IOException {
        var artifacts = new ArrayList<>(snapshot.artifacts());
        String associations = ManifestYaml.dump(new TreeMap<>(Map.of("files", files, "patterns", patterns)));
        artifacts.add(new Artifact("associations.yaml", "application/yaml", associations, List.of()));
        if (operations) artifacts.add(new Artifact(OPERATIONS_MARKER, "text/plain", OPERATIONS_OWNER, List.of()));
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
            associate(deployment, files, physical, relative(deployment, association.getKey()), association.getValue());
    }

    private static void associate(CheckoutDeployment deployment, Map<String, String> files, Map<Path, String> physical, String value, String schema) throws IOException {
        if (!value.endsWith(".yaml") && !value.endsWith(".yml") && !value.endsWith(".json")) return;
        var path = deployment.local(value);
        String relative = relative(deployment, path);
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
