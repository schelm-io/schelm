// SPDX-License-Identifier: Apache-2.0
package io.schelm.demo

import java.nio.file.Path

import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.FactAssignments
import io.schelm.api.FactBindings
import io.schelm.api.ModelFileLoader
import io.schelm.api.PackageMetadata
import io.schelm.order.OrderPreparer
import io.schelm.worker.WorkerPreparer
import io.schelm.runtime.JointPreparation
import io.schelm.runtime.OperationsContracts
import io.schelm.runtime.SelectedPreparation
import io.schelm.renderer.PackageRenderContext
import io.schelm.renderer.ScriptPackageRenderer
import io.schelm.distribution.ProductDescriptor
import io.schelm.distribution.ProductArchive
import groovy.transform.Memoized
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

    static Environment environment(String stage) {
        if (!(stage in ['test', 'prod'])) throw new IllegalArgumentException("Unknown Environment '$stage'. Available: prod, test")
        def descriptor = descriptor('operator')
        Class<?> type = descriptor.metadata().rootType('environment', Environment)
        requireOriginal('operator', descriptor.roleJar('environmentJar'), type)
        ModelFileLoader.loadKeyed(type, source('environment-model', stage + '.yaml'), stage, type.classLoader)
    }

    @Memoized
    static ProductDescriptor descriptor(String name) {
        File product = configuredFile("schelm.product.$name")
        ProductArchive.validate(product.toPath())
        new ZipFile(product).withCloseable { zip ->
            ProductDescriptor.read(zip.getInputStream(zip.getEntry('package.yaml')).bytes, "reference product $name")
        }
    }

    static PackageMetadata metadata(String name) { descriptor(name).metadata() }

    static Application application(String name, Closure<?> overrides = null) {
        Class<?> applicationType = metadata(name).rootType('application', Application)
        requireOriginal(name, descriptor(name).roleJar('applicationJar'), applicationType)
        ModelFileLoader.load(applicationType, applicationSource(name), [:], overrides) as Application
    }

    static io.schelm.renderer.PreparationResult prepare(String name, Environment selected, Application application) {
        def preparer = name == 'order' ? new OrderPreparer() : new WorkerPreparer()
        requireOriginal(name, descriptor(name).roleJar('preparerJar'), preparer.class)
        def metadata = metadata(name)
        FactAssignments assignments = null
        if (name == 'worker' && selected.name == 'prod') {
            File source = source('worker-model', 'worker-prod-assignments.yaml')
            assignments = ModelFileLoader.fromMap(FactAssignments, ModelFileLoader.readYaml(source), source.absolutePath, metadata.id)
        }
        def bindings = FactBindings.forPackage(selected, metadata.id, assignments)
        JointPreparation.prepare(preparer, metadata, application, selected,
            preparation(name).construct(application, bindings), ReferenceInputs.class.classLoader)
    }

    @Memoized
    private static SelectedPreparation preparation(String name) {
        def descriptor = descriptor(name)
        def loader = ReferenceInputs.class.classLoader
        def paths = descriptor.jars().collectEntries { member ->
            File artifact = configuredFile("schelm.member.${Path.of(member).fileName}")
            requireMemberOriginal(name, member, artifact)
            [(member): artifact.toPath()]
        }
        SelectedPreparation.admit(descriptor, { String member -> paths[member] },
            descriptor.metadata().rootType('application', Application, loader), loader, OperationsContracts.&isEngineApi)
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
        def descriptor = descriptor(name)
        def loader = ReferenceInputs.class.classLoader
        def targets = targetOwners(descriptor)
        descriptor.targetOwners().each { type, member ->
            requireOriginal(name, member, Class.forName(type, false, loader))
        }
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

    @Memoized
    private static boolean requireOriginal(String product, String member, Class<?> type) {
        File jar = new File(type.protectionDomain.codeSource.location.toURI())
        requireMemberOriginal(product, member, jar)
    }

    private static boolean requireMemberOriginal(String product, String member, File jar) {
        new ZipFile(configuredFile("schelm.product.$product")).withCloseable { zip ->
            byte[] archived = zip.getInputStream(zip.getEntry(member)).withCloseable { it.bytes }
            if (!jar.isFile() || !Arrays.equals(jar.bytes, archived))
                throw new IllegalArgumentException("Callable input $jar.name differs from its original Package member $member")
        }
        true
    }

    private static File configuredFile(String key) {
        String path = System.getProperty(key)
        if (!path) throw new IllegalArgumentException("Reference inputs need explicit '$key' configuration")
        new File(path)
    }
}
