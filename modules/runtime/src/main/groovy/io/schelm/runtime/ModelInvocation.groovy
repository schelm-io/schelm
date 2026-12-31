// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import groovy.transform.PackageScope
import io.schelm.api.Application
import io.schelm.api.FactAssignments
import io.schelm.api.ModelFileLoader
import io.schelm.distribution.PreparedProduct

import java.nio.file.Path

import static io.schelm.runtime.ModelRenderFailure.Stage.*

/** Owns the Package class space, Model completion and diagnostics for one invocation. */
@PackageScope
final class ModelInvocation {
    final ClassLoader loader
    private final ModelValidationDiagnostics diagnostics
    private ModelRenderFailure.Stage stage = PACKAGE_LOADING
    private List<ModelRenderFailure.ValidationDiagnostic> additionalDiagnostics = []

    private ModelInvocation(ClassLoader loader, ModelValidationDiagnostics diagnostics) {
        this.loader = loader
        this.diagnostics = diagnostics
    }

    static <T> T withPackages(PreparedProduct application, PreparedProduct operator, Closure<T> action) {
        List<File> jars = application.jars() + operator.jars()
        URL[] urls = jars.collect { it.toURI().toURL() } as URL[]
        new URLClassLoader(urls, ModelInvocation.class.classLoader).withCloseable { loader ->
            withLoader(loader, jars, action)
        }
    }

    static <T> T withLoader(ClassLoader loader, List<File> jars, Closure<T> action) {
        Thread thread = Thread.currentThread()
        ClassLoader previous = thread.contextClassLoader
        thread.contextClassLoader = loader
        try {
            ModelValidationDiagnostics.capture().withCloseable { diagnostics ->
                def invocation = new ModelInvocation(loader, diagnostics)
                try {
                    action(invocation)
                } catch (Exception | LinkageError | AssertionError failure) {
                    def facts = diagnostics.project(failure)
                    if (facts.empty && invocation.stage in [DATA_INPUTS, ENVIRONMENT_MODEL, FACT_ASSIGNMENTS, APPLICATION_MODEL])
                        facts = AuthoredConversionDiagnostic.project(failure, loader, jars)
                    throw new ModelRenderFailure(invocation.stage, facts + invocation.additionalDiagnostics, failure)
                }
            }
        } finally {
            thread.contextClassLoader = previous
        }
    }

    Map<String, Object> completeInputs(DeclaredInputs inputs, Path checkout, Map<String, String> selections) {
        diagnostics.clear()
        stage = DATA_INPUTS
        inputs.construct(checkout, selections).context()
    }

    void startEnvironment() {
        diagnostics.clear()
        stage = ENVIRONMENT_MODEL
    }

    void startInventory() {
        stage = FACT_INVENTORY
    }

    FactAssignments completeAssignments(File source, String applicationId) {
        stage = FACT_ASSIGNMENTS
        source == null ? null : ModelFileLoader.fromMap(
            FactAssignments, ModelFileLoader.readYaml(source), source.absolutePath, applicationId)
    }

    Application completeApplication(Class<?> type, File source, Map<String, Object> context) {
        diagnostics.clear()
        stage = APPLICATION_MODEL
        ModelFileLoader.load(type, source, context, null, loader)
    }

    void startPreparation(File application, File environment) {
        diagnostics.clear()
        stage = APP_OP_PREPARATION
        additionalDiagnostics = [
            new ModelRenderFailure.ValidationDiagnostic(application.absolutePath, 'Application source for AppOp'),
            new ModelRenderFailure.ValidationDiagnostic(environment.absolutePath, 'Environment source for AppOp')
        ]
    }

    void startRendering() {
        stage = RENDERING
        additionalDiagnostics = []
    }
}
