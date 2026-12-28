// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import io.schelm.artifact.ArtifactSnapshot
import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.EnvironmentDefinition
import io.schelm.api.EnvironmentProvider
import io.schelm.api.ModelFileLoader
import io.schelm.api.PackageMetadata
import io.schelm.renderer.ApplicationPackageRenderer
import io.schelm.renderer.PackageRenderContext
import io.schelm.distribution.PreparedProduct

/** Renders with resolved package artifacts and model sources. */
final class RenderRuntime {
    private RenderRuntime() {}

    static ArtifactSnapshot render(
        PreparedProduct applicationProduct,
        PreparedProduct operatorProduct,
        File baseSource,
        File overrides,
        File applicationSource,
        java.nio.file.Path descriptor,
        Map<String, String> inputSelections,
        String environmentName,
        PackageRenderContext renderContext,
        List<io.schelm.postprocess.ContributionProcessor.Step> operations,
        List<io.schelm.postprocess.ContributionProcessor.Step> schelm
    ) {
        org.slf4j.LoggerFactory.getLogger(RenderRuntime).debug('Rendering selected Package and Models')
        PackageMetadata applicationPackage = applicationProduct.metadata()
        PackageMetadata operatorPackage = operatorProduct.metadata()
        List<File> packageArtifacts = applicationProduct.jars() + operatorProduct.jars()
        URL[] urls = packageArtifacts.collect { it.toURI().toURL() } as URL[]
        new URLClassLoader(urls, RenderRuntime.class.classLoader).withCloseable { loader ->
            Thread thread = Thread.currentThread()
            ClassLoader previous = thread.contextClassLoader
            thread.contextClassLoader = loader
            def diagnostics = ModelValidationDiagnostics.capture()
            List<String> availableEnvironments = []
            ModelRenderFailure.Stage stage = ModelRenderFailure.Stage.PACKAGE_LOADING
            try {
                PackageRendererLoader.requireRendererSelection(applicationProduct, renderContext.rendererArtifact())
                Class<?> applicationType = applicationPackage.rootType('application', Application, loader)
                PackageMetadata environmentPackage = applicationPackage.modelClasses.containsKey('environment')
                    ? applicationPackage : operatorPackage
                Class<?> environmentType = environmentPackage.rootType('environment', Environment, loader)
                Class<?> operatorType = operatorPackage.rootType('environment', Environment, loader)
                // Validate every declared root's defining artifact before renderer construction or Model evaluation.
                PackageRendererLoader.requireRootSource(applicationType, applicationProduct.role('applicationJar'), 'applicationJar')
                PackageRendererLoader.requireRootSource(environmentType,
                    environmentPackage.is(applicationPackage) ? applicationProduct.role('environmentJar') : operatorProduct.role('environmentJar'), 'environmentJar')
                PackageRendererLoader.requireRootSource(operatorType, operatorProduct.role('environmentJar'), 'environmentJar')
                PackageRendererLoader.requireTargetSelection(applicationProduct.targetOwners(), renderContext.targetOwners())
                PackageRendererLoader.requireTargetSources(applicationProduct, loader)

                def definitionProduct = applicationPackage.modelClasses.containsKey('environments') ? applicationProduct : operatorProduct
                Class<?> definitionType = definitionProduct.metadata().modelClasses.containsKey('environments')
                    ? definitionProduct.metadata().rootType('environments', EnvironmentDefinition, loader) : EnvironmentProvider
                Class<?> overridesType = applicationPackage.modelClasses.containsKey('overrides')
                    ? applicationPackage.rootType('overrides', EnvironmentDefinition, loader) : null
                if (definitionType != EnvironmentProvider)
                    PackageRendererLoader.requireRootSource(definitionType, definitionProduct.role('environmentsJar'), 'environmentsJar')
                if (overridesType != null)
                    PackageRendererLoader.requireRootSource(overridesType, applicationProduct.role('overridesJar'), 'overridesJar')
                if (overrides != null && overridesType == null)
                    throw new IllegalArgumentException('Application must declare roots.overrides for typed Environment composition')
                DeclaredInputs inputs = DeclaredInputs.admit(applicationProduct, applicationType, loader)
                diagnostics.clear()
                stage = ModelRenderFailure.Stage.DATA_INPUTS
                def constructedInputs = inputs.construct(descriptor, inputSelections)
                Map<String, Object> inputContext = constructedInputs.context()
                diagnostics.clear()
                stage = ModelRenderFailure.Stage.PACKAGE_LOADING
                ApplicationPackageRenderer renderer = applicationProduct.descriptor().scriptRenderer()
                    ? PackageRendererLoader.loadScript(applicationProduct, loader)
                    : PackageRendererLoader.load(applicationPackage, applicationProduct.role('rendererJar'), loader)
                def preparer = AppOpPreparation.admit(applicationProduct, loader)
                diagnostics.clear()
                stage = ModelRenderFailure.Stage.BASE_ENVIRONMENTS
                EnvironmentDefinition base = ModelFileLoader.load(definitionType, baseSource, [:], null, loader)
                diagnostics.clear()
                stage = ModelRenderFailure.Stage.ENVIRONMENT_OVERRIDES
                EnvironmentDefinition completed = overrides == null ? base : ModelFileLoader.composeEnvironments(overridesType, base, overrides)
                Map<String, ? extends Environment> environments = completed.environments
                stage = ModelRenderFailure.Stage.ENVIRONMENT_SELECTION
                availableEnvironments = environments.keySet().findAll { it instanceof String }.take(16).sort()
                Environment selected = environments[environmentName]
                if (selected == null) {
                    throw new IllegalArgumentException("${overrides ?: baseSource}: unknown Environment '$environmentName'. Available: ${environments.keySet().sort()}")
                }
                if (!environmentType.isInstance(selected)) {
                    throw new IllegalArgumentException("Package '${applicationPackage.id}' requires Environment '${environmentType.name}', got '${selected.class.name}'")
                }
                diagnostics.clear()
                stage = ModelRenderFailure.Stage.APPLICATION_MODEL
                Application application = ModelFileLoader.load(applicationType, applicationSource, inputContext, null, loader)
                org.slf4j.LoggerFactory.getLogger(RenderRuntime).trace('Selected application Model completed')
                diagnostics.clear()
                stage = ModelRenderFailure.Stage.APP_OP_PREPARATION
                def appOp = preparer == null ? null : AppOpPreparation.prepare(preparer, applicationPackage, application, selected, loader)
                stage = ModelRenderFailure.Stage.RENDERING
                return io.schelm.postprocess.RenderPipeline.finish(
                    renderer.render(applicationPackage, selected, application, renderContext.forInvocation(loader, appOp)), operations, schelm)
            } catch (Exception | LinkageError | AssertionError failure) {
                def facts = diagnostics.project(failure)
                if (facts.empty && stage in [ModelRenderFailure.Stage.BASE_ENVIRONMENTS,
                        ModelRenderFailure.Stage.ENVIRONMENT_OVERRIDES, ModelRenderFailure.Stage.APPLICATION_MODEL,
                        ModelRenderFailure.Stage.DATA_INPUTS])
                    facts = AuthoredConversionDiagnostic.project(failure, loader, packageArtifacts)
                if (stage == ModelRenderFailure.Stage.APP_OP_PREPARATION) {
                    facts = facts + [
                        new ModelRenderFailure.ValidationDiagnostic(applicationSource.absolutePath, 'Application source for AppOp'),
                        new ModelRenderFailure.ValidationDiagnostic((overrides ?: baseSource).absolutePath, 'Environment source for AppOp')
                    ]
                }
                throw new ModelRenderFailure(stage, facts,
                        stage == ModelRenderFailure.Stage.ENVIRONMENT_SELECTION ? availableEnvironments : [], failure)
            } finally {
                diagnostics.close()
                thread.contextClassLoader = previous
            }
        }
    }

}
