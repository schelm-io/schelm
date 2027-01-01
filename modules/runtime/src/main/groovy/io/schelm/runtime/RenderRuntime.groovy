// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import io.schelm.artifact.ArtifactChecks
import io.schelm.artifact.ArtifactSnapshot
import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.FactAssignments
import io.schelm.api.FactBindings
import io.schelm.api.PackageMetadata
import io.schelm.renderer.ApplicationPackageRenderer
import io.schelm.renderer.PackageRenderContext
import io.schelm.distribution.PreparedProduct
import io.schelm.postprocess.RenderPipeline

import java.util.function.BiConsumer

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

    /**
     * The optional host callback runs after successful finalization and required checks,
     * inside the Package pair. Copy only detached target evidence from the requests.
     */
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
        List<io.schelm.postprocess.ContributionProcessor.Step> schelm,
        ScopedApplication scoped = null,
        BiConsumer<ArtifactSnapshot, List<ArtifactChecks.Request<?>>> afterChecks = null
    ) {
        File environmentSource = operationsSources.environment()
        org.slf4j.LoggerFactory.getLogger(RenderRuntime).debug('Rendering selected Package and Models')
        PackageMetadata applicationPackage = applicationProduct.metadata()
        ModelInvocation.withPackages(applicationProduct, operatorProduct, scoped) { invocation ->
            def loader = invocation.loader
            PackageRendererLoader.requireRendererSelection(applicationProduct, renderContext.rendererArtifact())
            Class<?> applicationType = applicationPackage.rootType('application', Application, loader)
            // Validate every declared root's defining artifact before renderer construction or Model evaluation.
            PackageRendererLoader.requireRootSource(applicationType, applicationProduct.role('applicationJar'), 'applicationJar')
            def operationsModels = OperationsModels.admit(operatorProduct, loader, operationsSources)
            def admittedContract = OperationsContracts.admit(applicationProduct, operatorProduct, loader)
            PackageRendererLoader.requireTargetSelection(applicationProduct.targetOwners(), renderContext.targetOwners())
            PackageRendererLoader.requireTargetSources(applicationProduct, loader)

            if (!applicationProduct.descriptor().scriptRenderer()) {
                Class<?> type = Class.forName(applicationPackage.renderEntryPoint, false, loader)
                    .asSubclass(ApplicationPackageRenderer)
                PackageRendererLoader.requireRootSource(type, applicationProduct.role('rendererJar'), 'rendererJar')
                type.getConstructor()
            }
            def preparerFactory = JointPreparation.admit(applicationProduct, loader)
            def preparation = SelectedPreparation.admit(applicationProduct, applicationType, loader, admittedContract)
            DeclaredInputs inputs = DeclaredInputs.admit(applicationProduct, applicationType, loader)
            def scopedAdmission = invocation.admitScopedApplication(applicationProduct, applicationType, scoped, inputs)
            // Admit the fixed host's target factories before reading any Models. The original Scripts execute later.
            ApplicationPackageRenderer scriptRenderer = applicationProduct.descriptor().scriptRenderer()
                ? PackageRendererLoader.loadScript(applicationProduct, loader) : null
            def scopedConstruction = invocation.prepareScopedApplication(scopedAdmission)
            Map<String, Object> inputContext = invocation.completeInputs(inputs, checkout, inputSelections)
            invocation.startEnvironment()
            Environment selected = operationsModels.construct(operationsSources, checkout, environmentName, loader)
            FactAssignments assignments = invocation.completeAssignments(assignmentSource, applicationPackage.id)
            invocation.startInventory()
            FactBindings bindings = FactBindings.forPackage(selected, applicationPackage.id, assignments,
                environmentSource.absolutePath, admittedContract,
                assignmentSource == null ? null : OperationsModels.origin(checkout, assignmentSource))
            Application application = invocation.completeApplication(applicationType, applicationSource, inputContext, scopedConstruction)
            org.slf4j.LoggerFactory.getLogger(RenderRuntime).trace('Selected application Model completed')
            invocation.startPreparation(applicationSource, environmentSource)
            bindings = preparation.construct(application, bindings)
            def preparer = preparerFactory?.newInstance()
            def preparationResult = JointPreparation.prepare(preparer, applicationPackage, application, selected, bindings, loader)
            invocation.startRendering()
            ApplicationPackageRenderer renderer = scriptRenderer
                ?: PackageRendererLoader.load(applicationPackage, applicationProduct.role('rendererJar'), loader)
            def rendered = renderer.render(applicationPackage, selected, application, renderContext.forInvocation(loader, preparationResult))
            ArtifactSnapshot checked = RenderPipeline.finish(rendered, operations, schelm)
            afterChecks?.accept(checked, rendered.checks())
            return checked
        }
    }

}
