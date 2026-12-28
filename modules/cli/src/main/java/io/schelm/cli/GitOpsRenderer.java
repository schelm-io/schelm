// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.artifact.ArtifactSnapshot;
import io.schelm.distribution.RepositoryAuthentication;
import io.schelm.runtime.RenderRuntime;
import io.schelm.runtime.OperationsSources;
import io.schelm.targets.yaml.KubernetesOwnership;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

/** Resolves a selected deployment and delegates rendering to the runtime. */
public final class GitOpsRenderer {
    private GitOpsRenderer() {}

    public static void resolve(File checkout) {
        resolve(checkout, null, null);
    }

    public static void resolve(File checkout, String deployment, RepositoryAuthentication authentication) {
        var input = CheckoutDeployment.read(checkout, deployment);
        stage(OperationFailure.Stage.RESOLUTION, () -> input.resolve(authentication));
    }

    public static void schemas(File checkout, String deployment) throws IOException {
        new SchemaExportService().export(CheckoutDeployment.read(checkout, deployment));
    }

    public static ArtifactSnapshot render(File checkout, String environmentName) {
        return render(CheckoutDeployment.read(checkout, null), environmentName);
    }

    static void renderTo(File checkout, String deployment, String environmentName, String output, PrintWriter out,
                         RenderOutputPolicy publisher) throws IOException {
        var input = CheckoutDeployment.read(checkout, deployment);
        var render = input.deployment().getRender();
        Path destination = stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> output != null ? Path.of(output)
                : render == null || render.getOutput() == null ? null : input.local(render.getOutput()));
        List<Path> protectedInputs = destination == null ? List.of() : stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            var exclusions = input.protectedInputs();
            exclusions.add(input.schemaDirectory());
            exclusions.addAll(input.neighbors());
            input.requireOwnedOutput(destination);
            return exclusions;
        });
        publisher.publish(input.checkout(), destination, protectedInputs, out, () -> render(input, environmentName));
    }

    private static ArtifactSnapshot render(CheckoutDeployment input, String environmentName) {
        var resolved = stage(OperationFailure.Stage.LOCK, input::cached);
        var metadata = resolved.application().metadata();
        var models = input.deployment().getModels();

        var sources = stage(OperationFailure.Stage.MODEL_SOURCES, () -> {
            var application = CheckoutDeployment.requireInput(input.local(models.getApplication()));
            var operations = new OperationsFilePlan(input, resolved.operator().descriptor()).select(environmentName).sources();
            var operationFiles = new ArrayList<File>();
            operationFiles.add(operations.environment());
            if (operations.overlay() != null) operationFiles.add(operations.overlay());
            for (var fragment : operations.shared()) operationFiles.add(fragment.source());
            for (var fragment : operations.stage()) operationFiles.add(fragment.source());
            for (var file : operationFiles) CheckoutDeployment.requireInput(file.toPath());
            String selectedAssignments = models.getFactAssignments().get(environmentName);
            File assignments = selectedAssignments == null ? null : CheckoutDeployment.requireInput(input.local(selectedAssignments));
            var selected = new ArrayList<>(List.of(input.descriptor(), application.toPath()));
            for (var file : operationFiles) selected.add(file.toPath());
            if (input.projectFile() != null) selected.add(input.projectFile());
            if (assignments != null) selected.add(assignments.toPath());
            for (String value : models.getInputs().values()) {
                Path path = input.local(value);
                if (Files.isRegularFile(path)) selected.add(path);
            }
            OperationsFilePlan.requireDistinct(selected);
            return new ModelFiles(application, operations, assignments);
        });

        var render = input.deployment().getRender();
        var context = stage(OperationFailure.Stage.RENDER_INPUTS, () -> {
            if (render != null && render.getInputs() != null) input.local(render.getInputs());
            return RenderSelectionResolver.resolve(input.checkout(), resolved.application(),
                    render == null ? null : render.getInputs(), render == null ? null : render.getDefaultNamespace());
        });
        return RenderRuntime.render(resolved.application(), resolved.operator(), sources.operations(), sources.assignments(),
                sources.application(), input.checkout(), models.getInputs(), environmentName, context, List.of(),
                List.of(new KubernetesOwnership(new KubernetesOwnership.Context(
                        input.deployment().getDeploymentId(), metadata.getId(), metadata.getVersion(), environmentName)).step()));
    }

    private record ModelFiles(File application, OperationsSources operations, File assignments) {}

    static <T> T stage(OperationFailure.Stage phase, Callable<T> action) {
        try {
            return action.call();
        } catch (Exception | LinkageError | AssertionError failure) {
            throw new OperationFailure(phase, failure);
        }
    }
}
