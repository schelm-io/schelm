// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.api.ModelFileLoader;
import io.schelm.artifact.ArtifactSnapshot;
import io.schelm.distribution.PackageResolver;
import io.schelm.distribution.RepositoryAuthentication;
import io.schelm.runtime.RenderRuntime;
import io.schelm.targets.yaml.KubernetesOwnership;

import java.io.File;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/** Resolves a GitOps checkout and delegates rendering to the runtime. */
public final class GitOpsRenderer {
    private GitOpsRenderer() {}

    private static GitOpsDescriptor descriptor(File checkout) {
        File descriptor = new File(checkout.getAbsoluteFile(), "schelm.yaml");
        Map<?, ?> mapping = null;
        try {
            mapping = ModelFileLoader.readYaml(descriptor);
            return GitOpsDescriptor.Create.FromStruct(mapping, descriptor.getAbsolutePath());
        } catch (Exception | LinkageError | AssertionError failure) {
            throw new OperationFailure(OperationFailure.Stage.DESCRIPTOR, DescriptorDiagnostics.describe(descriptor, mapping, failure));
        }
    }

    public static void resolve(File checkout) {
        resolve(checkout, null);
    }

    public static void resolve(File checkout, RepositoryAuthentication authentication) {
        var input = descriptor(checkout);
        stage(OperationFailure.Stage.RESOLUTION, () -> PackageResolver.resolve(checkout.toPath(), input.getRepository(),
                selection(input.getApplicationPackage()), selection(input.getOperatorPackage()), authentication));
    }

    public static void schemas(File checkout) throws IOException {
        var input = descriptor(checkout);
        var models = input.getModels();
        var paths = new ArrayList<String>();
        paths.add(models.getApplication());
        paths.add(models.getEnvironments());
        if (models.getOverrides() != null) paths.add(models.getOverrides());
        paths.addAll(models.getInputs().values());
        if (input.getRender() != null && input.getRender().getInputs() != null && !input.getRender().getInputs().isEmpty()) {
            paths.add(input.getRender().getInputs());
        }
        new SchemaExportService().export(checkout.toPath(), input.getRepository(),
                selection(input.getApplicationPackage()), selection(input.getOperatorPackage()), paths);
    }

    private static PackageResolver.Selection selection(PackageSelection input) {
        return new PackageResolver.Selection(input.getId(), input.getVersion(), input.getLocation());
    }

    public static ArtifactSnapshot render(File checkout, String environmentName) {
        var input = descriptor(checkout);
        var descriptor = new File(checkout.getAbsoluteFile(), "schelm.yaml");
        var models = input.getModels();

        var resolved = stage(OperationFailure.Stage.LOCK, () -> PackageResolver.cached(checkout.toPath(),
                input.getRepository(), selection(input.getApplicationPackage()), selection(input.getOperatorPackage())));
        var application = resolved.application().metadata();
        File baseSource = stage(OperationFailure.Stage.MODEL_SOURCES, () -> inputPath(descriptor, models.getEnvironments()));
        File overrides = models.getOverrides() == null ? null
                : stage(OperationFailure.Stage.MODEL_SOURCES, () -> inputPath(descriptor, models.getOverrides()));
        File applicationSource = stage(OperationFailure.Stage.MODEL_SOURCES, () -> inputPath(descriptor, models.getApplication()));

        var render = input.getRender();
        var context = stage(OperationFailure.Stage.RENDER_INPUTS, () -> RenderSelectionResolver.resolve(
                descriptor.toPath(), resolved.application(), render == null ? null : render.getInputs(),
                render == null ? null : render.getDefaultNamespace()));
        return RenderRuntime.render(resolved.application(), resolved.operator(), baseSource, overrides,
                applicationSource, descriptor.toPath(), models.getInputs(), environmentName, context, List.of(),
                List.of(new KubernetesOwnership(new KubernetesOwnership.Context(
                        input.getDeploymentId(), application.getId(), application.getVersion(), environmentName)).step()));
    }

    private static <T> T stage(OperationFailure.Stage phase, Callable<T> action) {
        try {
            return action.call();
        } catch (Exception | LinkageError | AssertionError failure) {
            throw new OperationFailure(phase, failure);
        }
    }

    private static File inputPath(File descriptor, String path) throws NoSuchFileException {
        File file = descriptor.getParentFile().toPath().resolve(path).normalize().toFile();
        if (!file.isFile() || !file.canRead()) throw new NoSuchFileException(file.toString());
        return file;
    }
}
