// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.targets.yaml.ManifestYaml;
import io.schelm.artifact.Artifact;
import io.schelm.artifact.ArtifactPublisher;
import io.schelm.artifact.ArtifactSnapshot;
import io.schelm.distribution.PackagedSchemas;
import io.schelm.distribution.PreparedProduct;
import io.schelm.runtime.OperationsInspection;
import io.schelm.runtime.OperationsModels;
import io.schelm.runtime.OperationsSourceFailure;
import org.slf4j.LoggerFactory;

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
    void export(CheckoutRepository.Target target) throws IOException {
        var deployment = target.selected();
        Path output = deployment.schemaDirectory();
        GitOpsRenderer.stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            deployment.protectPublication(output, deployment.protectedPaths(output, CheckoutSelection.Publication.SCHEMAS));
            return null;
        });
        var resolved = GitOpsRenderer.stage(OperationFailure.Stage.LOCK, target::replayMember);
        var release = target.release();
        var managed = release == null ? null : GitOpsRenderer.stage(OperationFailure.Stage.AUTHORING_SCHEMA,
                () -> OperationsInspection.managedMember(resolved.application().product(), resolved.operations().product()));
        var application = resolved.application().product().descriptor();
        var plan = GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES,
                () -> new OperationsFilePlan(deployment, resolved.operations().product().descriptor()));
        var files = new TreeMap<String, String>();
        var physical = new LinkedHashMap<Path, String>();
        var models = deployment.deployment().getModels();
        String serviceSchema = managed == null ? application.applicationType() + ".schema.json"
                : PackagedSchemas.authoredInputName(application.applicationType());
        associate(deployment, files, physical, models.getApplication(), serviceSchema);
        for (var entry : models.getInputs().entrySet()) {
            var declaration = application.inputs().get(entry.getKey());
            if (declaration == null) throw new IllegalArgumentException("Unknown models.inputs entry: " + entry.getKey());
            associate(deployment, files, physical, entry.getValue(), declaration.getType() + ".schema.json");
        }
        associateHostDocuments(deployment, files, physical);
        boolean overlays = associateOperations(deployment, plan, files, physical);
        if (overlays) OperationsModels.verifyOverlay(resolved.operations().product());
        var host = hostSchemas();
        var resources = managed == null ? PackagedSchemas.extract(resolved, host, overlays)
                : PackagedSchemas.extractManaged(resolved, host, overlays, managed,
                        release.registration().id() + "@" + release.version() + " at "
                        + relative(deployment, release.registration().selection()) + "#/version");
        publish(output, resources, files, false);
        if (!deployment.defaults().isEmpty()) {
            String service = managed == null
                    ? "The service uses the original complete Model schema. Template schemas and a partial service view are unavailable. "
                    : "The service schema accounts for the release-owned root version. ";
            LoggerFactory.getLogger(SchemaExportService.class).warn("Scoped Application editor support is limited. "
                    + service + "Defaults sources need Template-specific schemas and have no schema association. "
                    + "Defaults can supply fields that the editor marks as missing.");
        }
    }

    record OperationsExport(ArtifactSnapshot resources, Map<String, String> files) {}

    OperationsExport operations(CheckoutSelection deployment, PreparedProduct operator, OperationsFilePlan plan)
            throws IOException {
        var files = new TreeMap<String, String>();
        var physical = new LinkedHashMap<Path, String>();
        associateHostDocuments(deployment, files, physical);
        boolean overlays = associateOperations(deployment, plan, files, physical);
        if (overlays) OperationsModels.verifyOverlay(operator);
        return new OperationsExport(PackagedSchemas.extractOperations(operator, hostSchemas(), overlays), files);
    }

    private static final String OPERATIONS_MARKER = ".schelm-operations";
    private static final String OPERATIONS_OWNER = "ScHelm Operations schema output\n";
    private static final String GROUPED_DESCRIPTOR = GitOpsDescriptor.class.getName() + ".grouped.schema.json";

    void publishOperations(CheckoutSelection deployment, OperationsExport export) throws IOException {
        Path output = deployment.operationsSchemaDirectory();
        GitOpsRenderer.stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            deployment.protectPublication(output, deployment.protectedPaths(output, CheckoutSelection.Publication.OPERATIONS_SCHEMAS));
            requireOperationsOutputOwner(output);
            requireOperationsOutputOwner(ArtifactPublisher.publicationPaths(output).staging());
            return null;
        });
        publish(output, export.resources(), export.files(), true);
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

    static String relative(CheckoutSelection deployment, Path path) {
        return deployment.checkout().relativize(path).toString().replace(java.io.File.separatorChar, '/');
    }

    private static Map<String, byte[]> hostSchemas() {
        var schemas = new TreeMap<String, byte[]>();
        for (var schema : List.of(GitOpsRepository.class, GitOpsDescriptor.class, GitOpsRelease.class, OperationsProject.class)) {
            String name = schema.getName() + ".schema.json";
            schemas.put(name, PackagedSchemas.trusted(schema, name));
        }
        schemas.put(GROUPED_DESCRIPTOR, PackagedSchemas.trusted(GitOpsDescriptor.class, GROUPED_DESCRIPTOR));
        return schemas;
    }

    private static void associateHostDocuments(CheckoutSelection deployment, Map<String, String> files,
                                               Map<Path, String> physical) throws IOException {
        associate(deployment, files, physical, relative(deployment, deployment.repository().source),
                GitOpsRepository.class.getName() + ".schema.json");
        associate(deployment, files, physical, relative(deployment, deployment.projectFile()),
                OperationsProject.class.getName() + ".schema.json");
        if (deployment.descriptor() != null) {
            var release = deployment.repository().membership.get(deployment.registration().id());
            associate(deployment, files, physical, relative(deployment, deployment.descriptor()),
                    release == null ? GitOpsDescriptor.class.getName() + ".schema.json" : GROUPED_DESCRIPTOR);
            if (release != null)
                associate(deployment, files, physical, relative(deployment, release.selection()),
                        GitOpsRelease.class.getName() + ".schema.json");
        }
        if (deployment.assignment() != null)
            associate(deployment, files, physical, relative(deployment, deployment.assignment()),
                    "io.schelm.api.FactAssignments.builder-body.schema.json");
    }

    private static boolean associateOperations(CheckoutSelection deployment, OperationsFilePlan plan,
                                               Map<String, String> files, Map<Path, String> physical) {
        return GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES, () -> {
            var stage = plan.select(deployment.stageName());
            associateOperations(deployment, files, physical, stage.payloads());
            return stage.sources().overlay() != null;
        });
    }

    static void requireCompatibleTemplate(OperationsFilePlan plan, Path template, String schema) throws IOException {
        Path resolved = RenderOutputPolicy.resolvedPath(template);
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

    static boolean samePhysicalFile(Path first, Path second) throws IOException {
        return first.equals(second) || Files.exists(first) && Files.exists(second) && Files.isSameFile(first, second);
    }

    private static void publish(Path output, ArtifactSnapshot snapshot, Map<String, String> files,
                                boolean operations) throws IOException {
        var artifacts = new ArrayList<>(snapshot.artifacts());
        String associations = ManifestYaml.dump(new TreeMap<>(Map.of("files", files, "patterns", Map.of())));
        artifacts.add(new Artifact("associations.yaml", "application/yaml", associations, List.of()));
        if (operations) artifacts.add(new Artifact(OPERATIONS_MARKER, "text/plain", OPERATIONS_OWNER, List.of()));
        if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException("Schema export interrupted");
        ArtifactPublisher publisher;
        try {
            Files.createDirectories(output.getParent());
            publisher = new ArtifactPublisher(output);
        }
        catch (Exception failure) { throw new OperationFailure(OperationFailure.Stage.OUTPUT_PREPARATION, failure); }
        try { publisher.publish(new ArtifactSnapshot(artifacts, snapshot.transformations()), List.of()); }
        catch (ArtifactPublisher.FatalPublicationException failure) { throw failure; }
        catch (Exception failure) { throw new OperationFailure(OperationFailure.Stage.OUTPUT, failure); }
    }

    private static void associateOperations(CheckoutSelection deployment, Map<String, String> files,
                                            Map<Path, String> physical, Map<Path, OperationsFilePlan.Payload> associations) throws IOException {
        for (var association : associations.entrySet())
            associate(deployment, files, physical, relative(deployment, association.getKey()), association.getValue().schema());
    }

    private static void associate(CheckoutSelection deployment, Map<String, String> files, Map<Path, String> physical, String value, String schema) throws IOException {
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
