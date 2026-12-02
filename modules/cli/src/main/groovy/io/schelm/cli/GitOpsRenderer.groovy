// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.artifact.ArtifactSnapshot
import io.schelm.api.ModelFileLoader
import io.schelm.api.PackageMetadata
import io.schelm.runtime.RenderRuntime
import io.schelm.renderer.PackageRenderContext
import io.schelm.distribution.PackageResolver

/** Resolves a GitOps checkout and delegates rendering to the runtime. */
final class GitOpsRenderer {
    private GitOpsRenderer() {}

    private static GitOpsDescriptor descriptor(File checkout) {
        File descriptor = new File(checkout.absoluteFile, 'schelm.yaml')
        GitOpsDescriptor input
        Map inputMapping
        try {
            // Keep the parsed mapping for controlled advice only after the Schema rejects it.
            inputMapping = ModelFileLoader.readYaml(descriptor)
            input = GitOpsDescriptor.Create.FromStruct(inputMapping, descriptor.absolutePath)
        } catch (Exception | LinkageError | AssertionError failure) {
            throw new OperationFailure(OperationFailure.Stage.DESCRIPTOR, DescriptorDiagnostics.describe(descriptor, inputMapping, failure))
        }
        input
    }

    static void resolve(File checkout, io.schelm.distribution.RepositoryAuthentication authentication = null) {
        GitOpsDescriptor input = descriptor(checkout)
        stage(OperationFailure.Stage.RESOLUTION) {
            PackageResolver.resolve(checkout.toPath(), input.repository, selection(input.applicationPackage), selection(input.operatorPackage), authentication)
        }
    }

    static void schemas(File checkout) {
        GitOpsDescriptor input = descriptor(checkout)
        new SchemaExportService().export(checkout.toPath(), input.repository,
                selection(input.applicationPackage), selection(input.operatorPackage),
                [input.models.application, input.models.environments, input.models.overrides].findAll { it != null } +
                    input.models.inputs.values() + (input.render?.inputs ?: []))
    }

    private static PackageResolver.Selection selection(PackageSelection input) {
        new PackageResolver.Selection(input.id, input.version, input.location)
    }

    static ArtifactSnapshot render(File checkout, String environmentName) {
        GitOpsDescriptor input = descriptor(checkout)
        File descriptor = new File(checkout.absoluteFile, 'schelm.yaml')
        PackageSelection app = input.applicationPackage
        PackageSelection ops = input.operatorPackage
        ModelSources models = input.models

        def resolved = stage(OperationFailure.Stage.LOCK) { PackageResolver.cached(checkout.toPath(), input.repository, selection(app), selection(ops)) }
        PackageMetadata applicationPackage = resolved.application().metadata()
        File baseSource = stage(OperationFailure.Stage.MODEL_SOURCES) { inputPath(descriptor, models.environments, 'models.environments') }
        File overrides = models.overrides == null ? null : stage(OperationFailure.Stage.MODEL_SOURCES) { inputPath(descriptor, models.overrides, 'models.overrides') }
        File applicationSource = stage(OperationFailure.Stage.MODEL_SOURCES) { inputPath(descriptor, models.application, 'models.application') }

        PackageRenderContext context = stage(OperationFailure.Stage.RENDER_INPUTS) { RenderSelectionResolver.resolve(
            descriptor.toPath(), resolved.application(), input.render?.inputs, input.render?.defaultNamespace) }
        RenderRuntime.render(
            resolved.application(),
            resolved.operator(),
            baseSource,
            overrides,
            applicationSource,
            descriptor.toPath(),
            models.inputs,
            environmentName,
            context,
            [],
            [new io.schelm.targets.yaml.KubernetesOwnership(
                new io.schelm.targets.yaml.KubernetesOwnership.Context(
                    input.deploymentId, applicationPackage.id, applicationPackage.version, environmentName)).step()]
        )
    }

    private static <T> T stage(OperationFailure.Stage phase, Closure<T> action) {
        try { action.call() }
        catch (Exception | LinkageError | AssertionError failure) { throw new OperationFailure(phase, failure) }
    }

    private static File inputPath(File descriptor, String path, String member) {
        File file = descriptor.parentFile.toPath().resolve(path).normalize().toFile()
        if (!file.isFile() || !file.canRead()) {
            throw new java.nio.file.NoSuchFileException(file.toString())
        }
        file
    }
}
