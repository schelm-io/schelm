// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import io.schelm.artifact.ArtifactSnapshot
import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.FactAssignments
import io.schelm.api.FactBindings
import io.schelm.api.ModelFileLoader
import io.schelm.api.PackageMetadata
import io.schelm.renderer.ApplicationPackageRenderer
import io.schelm.renderer.PackageRenderContext
import io.schelm.distribution.PackageResolver
import io.schelm.distribution.PreparedProduct
import java.util.function.Predicate

/** Renders with resolved package artifacts and model sources. */
final class RenderRuntime {
    private RenderRuntime() {}

    static ArtifactSnapshot render(
        PreparedProduct applicationProduct,
        PreparedProduct operatorProduct,
        File environmentSource,
        File assignmentSource,
        File applicationSource,
        java.nio.file.Path checkout,
        Map<String, String> inputSelections,
        String environmentName,
        PackageRenderContext renderContext,
        List<io.schelm.postprocess.ContributionProcessor.Step> operations,
        List<io.schelm.postprocess.ContributionProcessor.Step> schelm
    ) {
        render(applicationProduct, operatorProduct, new OperationsSources(environmentSource, null, [], []),
            assignmentSource, applicationSource, checkout, inputSelections, environmentName, renderContext, operations, schelm)
    }

    static ArtifactSnapshot render(
        PreparedProduct applicationProduct,
        PreparedProduct operatorProduct,
        OperationsSources operationsSources,
        File assignmentSource,
        File applicationSource,
        java.nio.file.Path checkout,
        Map<String, String> inputSelections,
        String environmentName,
        PackageRenderContext renderContext,
        List<io.schelm.postprocess.ContributionProcessor.Step> operations,
        List<io.schelm.postprocess.ContributionProcessor.Step> schelm
    ) {
        File environmentSource = operationsSources.environment()
        org.slf4j.LoggerFactory.getLogger(RenderRuntime).debug('Rendering selected Package and Models')
        PackageMetadata applicationPackage = applicationProduct.metadata()
        List<File> packageArtifacts = applicationProduct.jars() + operatorProduct.jars()
        URL[] urls = packageArtifacts.collect { it.toURI().toURL() } as URL[]
        new URLClassLoader(urls, RenderRuntime.class.classLoader).withCloseable { loader ->
            Thread thread = Thread.currentThread()
            ClassLoader previous = thread.contextClassLoader
            thread.contextClassLoader = loader
            def diagnostics = ModelValidationDiagnostics.capture()
            ModelRenderFailure.Stage stage = ModelRenderFailure.Stage.PACKAGE_LOADING
            try {
                PackageRendererLoader.requireRendererSelection(applicationProduct, renderContext.rendererArtifact())
                Class<?> applicationType = applicationPackage.rootType('application', Application, loader)
                // Validate every declared root's defining artifact before renderer construction or Model evaluation.
                PackageRendererLoader.requireRootSource(applicationType, applicationProduct.role('applicationJar'), 'applicationJar')
                def operationsModels = OperationsModels.admit(operatorProduct, loader, operationsSources)
                Set<Class<?>> admittedContracts = PackageResolver.admittedContractTypes(applicationProduct, operatorProduct)
                    .collect { Class.forName(it, false, loader) }.toSet()
                Predicate<Class<?>> admittedContract = { Class<?> contract ->
                    OperationsContracts.isEngineApi(contract) || admittedContracts.contains(contract)
                }
                PackageRendererLoader.requireTargetSelection(applicationProduct.targetOwners(), renderContext.targetOwners())
                PackageRendererLoader.requireTargetSources(applicationProduct, loader)

                if (!applicationProduct.descriptor().scriptRenderer()) {
                    Class<?> type = Class.forName(applicationPackage.renderEntryPoint, false, loader)
                        .asSubclass(ApplicationPackageRenderer)
                    PackageRendererLoader.requireRootSource(type, applicationProduct.role('rendererJar'), 'rendererJar')
                    type.getConstructor()
                }
                def preparerFactory = AppOpPreparation.admit(applicationProduct, loader)
                def preparation = SelectedPreparation.admit(applicationProduct.descriptor(),
                    { String member -> applicationProduct.directory().resolve(member) }, applicationType, loader, admittedContract)
                DeclaredInputs inputs = DeclaredInputs.admit(applicationProduct, applicationType, loader)
                // Admit the fixed host's target factories before reading any Models. The original Scripts execute later.
                ApplicationPackageRenderer scriptRenderer = applicationProduct.descriptor().scriptRenderer()
                    ? PackageRendererLoader.loadScript(applicationProduct, loader) : null
                diagnostics.clear()
                stage = ModelRenderFailure.Stage.DATA_INPUTS
                def constructedInputs = inputs.construct(checkout, inputSelections)
                Map<String, Object> inputContext = constructedInputs.context()
                diagnostics.clear()
                stage = ModelRenderFailure.Stage.ENVIRONMENT_MODEL
                Environment selected = operationsModels.construct(operationsSources, checkout, environmentName, loader)
                stage = ModelRenderFailure.Stage.FACT_ASSIGNMENTS
                FactAssignments assignments = assignmentSource == null ? null : ModelFileLoader.fromMap(
                    FactAssignments, ModelFileLoader.readYaml(assignmentSource), assignmentSource.absolutePath, applicationPackage.id)
                stage = ModelRenderFailure.Stage.FACT_INVENTORY
                FactBindings bindings = FactBindings.forPackage(selected, applicationPackage.id, assignments, environmentSource.absolutePath, admittedContract)
                diagnostics.clear()
                stage = ModelRenderFailure.Stage.APPLICATION_MODEL
                Application application = ModelFileLoader.load(applicationType, applicationSource, inputContext, null, loader)
                org.slf4j.LoggerFactory.getLogger(RenderRuntime).trace('Selected application Model completed')
                diagnostics.clear()
                stage = ModelRenderFailure.Stage.APP_OP_PREPARATION
                bindings = preparation.construct(application, bindings)
                def preparer = preparerFactory?.newInstance()
                def appOp = AppOpPreparation.prepare(preparer, applicationPackage, application, selected, bindings, loader)
                stage = ModelRenderFailure.Stage.RENDERING
                ApplicationPackageRenderer renderer = scriptRenderer
                    ?: PackageRendererLoader.load(applicationPackage, applicationProduct.role('rendererJar'), loader)
                return io.schelm.postprocess.RenderPipeline.finish(
                    renderer.render(applicationPackage, selected, application, renderContext.forInvocation(loader, appOp)), operations, schelm)
            } catch (Exception | LinkageError | AssertionError failure) {
                def facts = diagnostics.project(failure)
                if (facts.empty && stage in [ModelRenderFailure.Stage.ENVIRONMENT_MODEL,
                        ModelRenderFailure.Stage.FACT_ASSIGNMENTS, ModelRenderFailure.Stage.APPLICATION_MODEL,
                        ModelRenderFailure.Stage.DATA_INPUTS])
                    facts = AuthoredConversionDiagnostic.project(failure, loader, packageArtifacts)
                if (stage == ModelRenderFailure.Stage.APP_OP_PREPARATION) {
                    facts = facts + [
                        new ModelRenderFailure.ValidationDiagnostic(applicationSource.absolutePath, 'Application source for AppOp'),
                        new ModelRenderFailure.ValidationDiagnostic(environmentSource.absolutePath, 'Environment source for AppOp')
                    ]
                }
                throw new ModelRenderFailure(stage, facts, failure)
            } finally {
                diagnostics.close()
                thread.contextClassLoader = previous
            }
        }
    }

}
