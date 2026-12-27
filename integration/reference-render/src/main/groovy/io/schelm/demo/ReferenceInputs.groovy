// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import java.nio.file.Path

import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.EnvironmentProvider
import io.schelm.api.ModelFileLoader
import io.schelm.api.PackageMetadata
import io.schelm.environment.OrderEnvironments
import io.schelm.environment.OrderEnvironment
import io.schelm.order.OrderPreparer
import io.schelm.worker.WorkerPreparer
import io.schelm.runtime.AppOpPreparation
import io.schelm.worker.WorkerEnvironments
import io.schelm.renderer.PackageRenderContext
import io.schelm.renderer.ScriptPackageRenderer
import io.schelm.distribution.ProductDescriptor
import java.util.zip.ZipFile

/** Explicit paths for the local two-application fixture, supplied by its Gradle tasks. */
final class ReferenceInputs {
    private ReferenceInputs() {}

    static File source(String module, String name) {
        new File(configuredFile('schelm.operatorDirectory'), "$module/models/$name")
    }

    static File applicationSource(String name) {
        def scripts = [order: 'application.acme-order-application.yaml',
            worker: 'application.acme-worker-application.yaml']
        if (!scripts.containsKey(name)) throw new IllegalArgumentException("Unknown reference application '$name'")
        source("$name-model", scripts[name])
    }

    static EnvironmentProvider sharedEnvironments() {
        ModelFileLoader.load(EnvironmentProvider,
            source('environment-model', 'environments.acme-platform-environments.groovy'))
    }

    static OrderEnvironments orderEnvironments(EnvironmentProvider shared) {
        OrderEnvironments.Create.ForBase(shared,
            source('order-model', 'environments.acme-order-environments.yaml'))
    }

    static WorkerEnvironments workerEnvironments(EnvironmentProvider shared) {
        WorkerEnvironments.Create.ForBase(shared,
            source('worker-model', 'environments.acme-worker-environments.yaml'))
    }

    static PackageMetadata metadata(String name) {
        PackageMetadata.fromPackage(configuredFile("schelm.package.$name"))
    }

    static Application application(String name, Closure<?> overrides = null) {
        Class<?> applicationType = metadata(name).rootType('application', Application)
        ModelFileLoader.load(applicationType, applicationSource(name), [:], overrides) as Application
    }

    static OrderEnvironment orderEnvironment(Environment selected) {
        if (selected instanceof OrderEnvironment) return (OrderEnvironment) selected
        OrderEnvironment.Create.With(copyFrom: selected, selected.name) {
            auditDatabase { host "postgres-audit-${selected.name}.database.svc"; port 5432 }
        }
    }

    static io.schelm.renderer.PreparedAppOp prepare(String name, Environment selected, Application application) {
        def preparer = name == 'order' ? new OrderPreparer() : new WorkerPreparer()
        AppOpPreparation.prepare(preparer, metadata(name), application,
            name == 'order' ? orderEnvironment(selected) : selected, ReferenceInputs.class.classLoader)
    }

    static Map<String, Path> targetOwners(ProductDescriptor descriptor) {
        def artifacts = ['kubernetes', 'strimzi'].collectEntries { module ->
            Path artifact = configuredFile("schelm.targets.${module}").toPath()
            [(artifact.fileName): artifact]
        }
        descriptor.targetOwners().collectEntries { type, member ->
            Path artifact = artifacts[Path.of(member).fileName]
            assert artifact != null : "No maintained artifact for $member"
            [(type): artifact]
        }
    }

    static String rendered(String name, Environment selected, Application application) {
        def descriptor = new ZipFile(configuredFile("schelm.product.$name")).withCloseable { zip ->
            ProductDescriptor.read(zip.getInputStream(zip.getEntry('package.yaml')).bytes, 'reference product ' + name)
        }
        def loader = ReferenceInputs.class.classLoader
        def targets = targetOwners(descriptor)
        def renderer = new ScriptPackageRenderer(descriptor, targets, loader)
        def context = new PackageRenderContext(null, targets,
            new File(configuredFile('schelm.renderSources'), name + '/render').toPath(),
            descriptor.scriptEntries(), descriptor.scriptHelpers(),
            'reference-demo:' + name, null, name + '-workloads', loader, prepare(name, selected, application))
        def artifacts = io.schelm.postprocess.RenderPipeline.finish(
            renderer.render(metadata(name), selected, application, context), [],
            [new io.schelm.targets.yaml.KubernetesOwnership(
                new io.schelm.targets.yaml.KubernetesOwnership.Context('acme-' + name, metadata(name).id,
                    metadata(name).version, selected.name)).step()]).artifacts()
        if (artifacts.size() != 1 || artifacts[0].mediaType() != 'application/yaml')
            throw new IllegalArgumentException('Reference demo requires exactly one YAML artifact')
        artifacts[0].content()
    }

    private static File configuredFile(String key) {
        String path = System.getProperty(key)
        if (!path) throw new IllegalArgumentException("Reference inputs need explicit '$key' configuration")
        new File(path)
    }
}
