// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.targets.yaml.ManifestYaml;
import io.schelm.artifact.Artifact;
import io.schelm.artifact.ArtifactPublisher;
import io.schelm.artifact.ArtifactSnapshot;
import io.schelm.distribution.PackagedSchemas;
import io.schelm.distribution.PreparedProduct;
import io.schelm.runtime.OperationsModels;
import io.schelm.runtime.OperationsSourceFailure;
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
            requireOperationsOutputOwner(output);
            requireOperationsOutputOwner(ArtifactPublisher.publicationPaths(output).staging());
            return null;
        });
        publish(output, export.resources(), export.files(), export.patterns(), true);
    }

    private static void requireOperationsOutputOwner(Path path) throws IOException {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return;
        Path marker = path.resolve(OPERATIONS_MARKER);
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)
                || Files.size(marker) != OPERATIONS_OWNER.length()
                || !Files.readString(marker).equals(OPERATIONS_OWNER))
            throw new WorkbenchProblem("An Operations schema publication path is already in use");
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
            var stages = plan.configuredStages();
            if (stages.isEmpty()) {
                patterns.put("environments/*.yaml", plan.environmentBody());
                associateOperations(deployment, files, physical, plan.defaultFragmentSchemas());
            }
            for (var stage : stages) {
                overlays |= stage.sources().overlay() != null;
                associateOperations(deployment, files, physical, stage.payloads());
            }
            return overlays;
        });
    }

    static void requireCompatibleTemplate(CheckoutDeployment deployment, OperationsFilePlan plan,
                                          Path template, String schema) throws IOException {
        Path resolved = RenderOutputPolicy.resolvedPath(template);
        if (!schema.equals(plan.environmentBody()) && deployment.isConventionalEnvironment(resolved))
            throw new OperationsSourceFailure(template.toFile(), null,
                    "Conflicting authoring schemas for the conventional Environment path");
        for (var stage : plan.configuredStages()) {
            for (var association : stage.payloads().entrySet()) {
                if (schema.equals(association.getValue().schema())) continue;
                Path other = RenderOutputPolicy.resolvedPath(association.getKey());
                if (samePhysicalFile(resolved, other) || RenderOutputPolicy.samePortablePath(resolved, other))
                    throw new OperationsSourceFailure(template.toFile(), null,
                            "Conflicting authoring schemas for the template path", association.getKey().toFile());
            }
        }
    }

    private static boolean samePhysicalFile(Path first, Path second) throws IOException {
        return first.equals(second) || Files.exists(first) && Files.exists(second) && Files.isSameFile(first, second);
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
                                            Map<Path, String> physical, Map<Path, OperationsFilePlan.Payload> associations) throws IOException {
        for (var association : associations.entrySet())
            associate(deployment, files, physical, relative(deployment, association.getKey()), association.getValue().schema());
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
                if (!schema.equals(entry.getValue()) && samePhysicalFile(real, entry.getKey()))
                    throw new IllegalArgumentException("Conflicting authoring schemas for " + relative);
            }
        }
        files.put(relative, schema);
    }
}
