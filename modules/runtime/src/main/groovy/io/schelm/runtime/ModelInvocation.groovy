// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import com.blackbuild.klum.ast.runtime.KlumBuilder
import com.blackbuild.klum.ast.runtime.KlumConstruction
import com.blackbuild.klum.ast.runtime.KlumFactory
import groovy.transform.PackageScope
import io.schelm.api.Application
import io.schelm.api.FactAssignments
import io.schelm.api.ModelFileLoader
import io.schelm.distribution.PreparedProduct

import java.lang.annotation.AnnotationFormatError
import java.nio.file.Path
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.function.Consumer
import java.util.function.Supplier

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

    static <T> T withPackages(PreparedProduct application, PreparedProduct operator,
                              ScopedApplication scoped, Closure<T> action) {
        if (scoped == null) return withPackages(application, operator, action)
        if (Thread.currentThread().isInterrupted()) throw new CancellationException('Scoped Model invocation interrupted')

        // KlumAST Template scopes overlay caller state. A scoped checkout owns the entire recipe lineage.
        var task = new FutureTask<T>({ withPackages(application, operator, action) } as Callable<T>)
        Thread worker = Thread.startVirtualThread(task)
        try {
            return task.get()
        } catch (InterruptedException interrupted) {
            worker.interrupt()
            // Return after the Package action and its lexical scopes have unwound.
            while (worker.isAlive()) {
                try {
                    worker.join()
                } catch (InterruptedException repeated) {
                    worker.interrupt()
                }
            }
            Thread.currentThread().interrupt()
            throw interrupted
        } catch (ExecutionException failure) {
            throw failure.cause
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

    record ScopedAdmission(ScopedApplication sources, KlumFactory<?> factory, DeclaredInputs inputs) {}
    record ScopedConstruction(ScopedAdmission admission, Application recipe) {}

    ScopedAdmission admitScopedApplication(PreparedProduct product, Class<?> type, ScopedApplication scoped,
                                           DeclaredInputs inputs) {
        if (scoped == null) return null
        def previousStage = stage
        boolean managed = scoped.managedVersion() != null
        ManagedMember member = null
        ScopedRootCommands.Reserved reserved
        stage = APPLICATION_MODEL
        if (managed) {
            stage = PACKAGE_LOADING
            if (scoped.managedVersion() != product.descriptor().version())
                throw new IllegalArgumentException('Managed release version differs from the admitted Application Package version')
            reserved = readCommands(type, scoped.service(), inputs, true)
            member = ManagedMember.read(product, type, reserved)
        } else {
            reserved = readCommands(type, scoped.defaults().first(), inputs)
        }
        stage = APPLICATION_MODEL
        Set<String> serviceReserved = reserved.links() + (managed ? member.rootNames() : [])
        Set<String> defaultsReserved = serviceReserved + reserved.version()
        for (def input : scoped.defaults()) requireUnreserved(input, defaultsReserved, member)
        requireUnreserved(scoped.service(), serviceReserved, member)
        additionalDiagnostics = []

        if (managed) stage = PACKAGE_LOADING
        KlumFactory<?> factory = managed ? ManagedMember.factory(type) : type.Create
        if (factory.getModelType() !== type)
            throw new IllegalArgumentException('Factory effective root differs from admitted Application Class')
        stage = previousStage
        new ScopedAdmission(scoped, factory, inputs)
    }

    ScopedConstruction prepareScopedApplication(ScopedAdmission admitted) {
        if (admitted == null) return null
        def previousStage = stage
        stage = APPLICATION_MODEL
        Class<?> type = admitted.factory().getModelType()
        // Each real recipe applies the native Struct contract before other Models are completed.
        Application folded = null
        for (def input : admitted.sources().defaults()) {
            scopedSource(input, 'Selected Application defaults source')
            Closure<Application> define = { admitted.factory().Template.FromStruct(input.body(), input.source().toString()) }
            folded = folded == null ? define.call() : type.Template.With(folded, define)
        }
        additionalDiagnostics = []
        stage = previousStage
        new ScopedConstruction(admitted, folded)
    }

    private ScopedRootCommands.Reserved readCommands(Class<?> type, ScopedApplication.Yaml source, DeclaredInputs inputs,
                                                     boolean managed = false) {
        try {
            return ScopedRootCommands.read(type, inputs.scopedLinks(), managed)
        } catch (IllegalArgumentException | ReflectiveOperationException failure) {
            scopedSource(source, ModelValidationDiagnostics.text(failure.message, 512))
            throw failure
        } catch (AnnotationFormatError failure) {
            scopedSource(source, 'Malformed generated input annotation')
            throw new IllegalArgumentException('Malformed generated input annotation', failure)
        }
    }

    private void requireUnreserved(ScopedApplication.Yaml input, Set<String> names, ManagedMember managed) {
        String reserved = names.findAll { input.body().containsKey(it) }.sort().find()
        if (reserved == null) return
        String pointer = reserved.replace('~', '~0').replace('/', '~1')
        String advice = managed?.rootNames()?.contains(reserved)
            ? 'Application version is supplied by the release' : 'Reserved scoped Application member'
        additionalDiagnostics = [new ModelRenderFailure.ValidationDiagnostic(
            ModelValidationDiagnostics.text("${input.source()}#/${pointer}", 512), advice)]
        throw new IllegalArgumentException(advice)
    }

    private void scopedSource(ScopedApplication.Yaml input, String advice) {
        additionalDiagnostics = [new ModelRenderFailure.ValidationDiagnostic(
            ModelValidationDiagnostics.text("${input.declaration()} selects ${input.source()}", 512), advice)]
    }

    Application completeApplication(Class<?> type, File source, Map<String, Object> context,
                                    ScopedConstruction scoped = null) {
        diagnostics.clear()
        stage = APPLICATION_MODEL
        if (scoped == null) return ModelFileLoader.load(type, source, context, null, loader)

        def admitted = scoped.admission()
        KlumFactory<?> factory = admitted.factory()
        def service = admitted.sources().service()
        String version = admitted.sources().managedVersion()
        scopedSource(service, 'Selected Application service source')
        String origin = service.source().toString()
        boolean initialized = false
        Consumer<KlumBuilder<?>> initialize = { root ->
            if (version != null) {
                if (initialized) throw new IllegalStateException('Managed root initializer ran more than once')
                ManagedMember.bind(root, type, version)
                initialized = true
            }
            admitted.inputs().bind(root, context)
        } as Consumer<KlumBuilder<?>>
        Supplier<Application> construct = {
            if (factory instanceof KlumFactory.Keyed) {
                String name = service.source().fileName.toString()
                return factory.FromStruct(name.substring(0, name.lastIndexOf('.')), service.body(), origin)
            }
            factory.FromStruct(service.body(), origin)
        } as Supplier<Application>
        Closure<Application> ordinary = { KlumConstruction.withRootInitializer(factory, initialize, construct) }
        Application completed = scoped.recipe() == null ? ordinary.call() : type.Template.With(scoped.recipe(), ordinary)
        if (completed.getClass() !== type)
            throw new IllegalArgumentException('Completed Application Class differs from admitted Class')
        if (version != null && (!initialized || !ManagedMember.matches(completed, version)))
            throw new IllegalArgumentException('Managed Application version did not survive ordinary completion')
        String changed = admitted.inputs().changedBinding(completed, context)
        if (changed != null) {
            additionalDiagnostics = [new ModelRenderFailure.ValidationDiagnostic(
                ModelValidationDiagnostics.text("${origin}#/${changed}", 512),
                'Reserved context identity changed during completion')]
            throw new IllegalArgumentException('Reserved context was replaced or defaulted')
        }
        additionalDiagnostics = []
        completed
    }

    void startPreparation(File application, File environment) {
        diagnostics.clear()
        stage = JOINT_PREPARATION
        additionalDiagnostics = [
            new ModelRenderFailure.ValidationDiagnostic(application.absolutePath, 'Application source for Joint Preparation'),
            new ModelRenderFailure.ValidationDiagnostic(environment.absolutePath, 'Environment source for Joint Preparation')
        ]
    }

    void startRendering() {
        stage = RENDERING
        additionalDiagnostics = []
    }
}
