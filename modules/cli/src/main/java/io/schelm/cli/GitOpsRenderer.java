// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.artifact.ArtifactSnapshot;
import io.schelm.distribution.RepositoryAuthentication;
import io.schelm.cli.invocation.OpsInvocation;
import io.schelm.runtime.RenderRuntime;
import io.schelm.runtime.OperationsSources;
import io.schelm.targets.yaml.KubernetesOwnership;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;

/** Resolves a selected deployment and delegates rendering to the runtime. */
public final class GitOpsRenderer {
    private GitOpsRenderer() {}

    public static void resolve(File checkout) {
        resolve(checkout, null, null);
    }

    public static void resolve(File checkout, String deployment, RepositoryAuthentication authentication) {
        resolve(request(checkout, deployment, null), authentication);
    }

    /** Resolves the selected scope and returns its verified checkout-relative lock path. */
    public static Path resolve(GitOpsTarget request, RepositoryAuthentication authentication) {
        var input = CheckoutRepository.select(request, true);
        stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            RenderOutputPolicy.protectPath(input.lock(), input.protectedPaths(input.lock(), CheckoutSelection.Publication.LOCK));
            return null;
        });
        stage(OperationFailure.Stage.RESOLUTION, () -> {
            input.resolve(authentication);
            return null;
        });
        return input.checkout().relativize(input.lock());
    }

    public static void schemas(File checkout, String deployment) throws IOException {
        schemas(request(checkout, deployment, null));
    }

    public static void schemas(GitOpsTarget request) throws IOException {
        new SchemaExportService().export(CheckoutRepository.select(request, false));
    }

    public static ArtifactSnapshot render(File checkout, String environmentName) {
        return render(request(checkout, null, environmentName));
    }

    public static ArtifactSnapshot render(GitOpsTarget request) {
        return render(CheckoutRepository.select(request, false));
    }

    private static GitOpsTarget request(File checkout, String deployment, String stage) {
        return new GitOpsTarget(Path.of("").toAbsolutePath(), checkout.getPath(), null, deployment, null, stage);
    }

    public static void renderTo(GitOpsTarget request, String output, PrintWriter out,
                         RenderOutputPolicy publisher) throws IOException {
        var input = CheckoutRepository.select(request, false);
        Path destination = stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            if (output == null) return input.configuredOutput();
            if (output.isBlank()) throw new CheckoutProblem("An explicit output path must not be blank");
            return input.repository().paths.invocationPath(request.cwd().resolve(output).normalize());
        });
        List<Path> protectedInputs = destination == null ? List.of() : stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            input.requireOwnedOutput(destination);
            var exclusions = input.protectedPaths(destination, CheckoutSelection.Publication.RENDER);
            input.protectPublication(destination, exclusions);
            return exclusions;
        });
        if (destination != null && output == null && Files.notExists(destination.getParent())) {
            // A cold declared destination has no publisher state to prepare before rendering.
            // Avoid leaving a new stage directory after a failed render.
            var snapshot = render(input);
            stage(OperationFailure.Stage.OUTPUT_PREPARATION, () -> Files.createDirectories(destination.getParent()));
            publisher.publish(input.checkout(), destination, protectedInputs, out, () -> snapshot);
        } else {
            publisher.publish(input.checkout(), destination, protectedInputs, out, () -> render(input));
        }
    }

    /** Runs an intrinsic Operations command using the same selectors as the CLI. */
    public static void operations(OpsInvocation request, PrintWriter out) throws IOException {
        new OperationsWorkbench().execute(request, out);
    }

    private static ArtifactSnapshot render(CheckoutSelection input) {
        String environmentName = input.stageName();
        var resolved = stage(OperationFailure.Stage.LOCK, input::cached);
        var metadata = resolved.application().metadata();
        var models = input.deployment().getModels();

        var sources = stage(OperationFailure.Stage.MODEL_SOURCES, () -> {
            var application = CheckoutPaths.requireInput(input.local(models.getApplication()));
            var operations = new OperationsFilePlan(input, resolved.operator().descriptor()).select(environmentName);
            operations.requireFiles();
            Path assignment = input.assignment();
            File assignments = assignment == null ? null : CheckoutPaths.requireInput(assignment);
            return new ModelFiles(application, operations.sources(), assignments);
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
        } catch (OperationFailure failure) {
            throw failure;
        } catch (Exception | LinkageError | AssertionError failure) {
            throw new OperationFailure(phase, failure);
        }
    }
}
