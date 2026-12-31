// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.runtime.KlumBuilder
import com.blackbuild.klum.ast.runtime.KlumFactory
import com.blackbuild.klum.ast.runtime.KlumKeyedModelObject
import com.blackbuild.klum.ast.runtime.generated.GeneratedInput
import io.schelm.api.Environment
import io.schelm.api.Fact
import io.schelm.api.FactEntry
import io.schelm.api.FactInventory
import io.schelm.api.FactProvider
import io.schelm.api.FactPublicationFailure
import io.schelm.api.ModelFileLoader
import io.schelm.binding.ProvisionDeclarations
import io.schelm.distribution.PackagedSchemas
import io.schelm.distribution.PreparedProduct
import io.schelm.distribution.PackageVerificationException
import io.schelm.renderexec.PreparedProvisionFailure
import org.codehaus.groovy.runtime.InvokerHelper

import java.lang.reflect.Modifier
import java.nio.file.Path

/** Admits compiled Operations roots, then completes the selected original documents. */
final class OperationsModels {
    private record Contribution(Iterable<FactEntry> entries, FactProvider group) {}
    private record Root(Class<?> type, boolean keyed, String keyMember) {}
    private static final class Overlay {
        final Map<String, Boolean> members
        final Map<String, String> childMembers

        Overlay(Map<String, Boolean> members, Map<String, String> childMembers) {
            this.members = members
            this.childMembers = childMembers
        }
    }
    private final Root environment
    private final Map<String, Root> fragments
    private final Map<String, String> roles
    private final Overlay override

    private OperationsModels(Root environment, Map<String, Root> fragments, Map<String, String> roles,
                             Overlay override) {
        this.environment = environment
        this.fragments = fragments
        this.roles = roles
        this.override = override
    }

    static OperationsModels admit(PreparedProduct product, ClassLoader loader, OperationsSources sources) {
        Class<?> environment = product.metadata().rootType('environment', Environment, loader)
        PackageRendererLoader.requireRootSource(environment, product.role('environmentJar'), 'environmentJar')
        product.descriptor().providesContracts().each { id, offer ->
            offer.types.each { name ->
                PackageRendererLoader.requireRootSource(Class.forName(name, false, loader),
                    product.directory().resolve(offer.jar), "contract $id")
            }
        }
        def roots = product.descriptor().schema().roots
        PackagedSchemas.verifyFragmentSchemas(product)
        Map<String, Root> fragments = [:]
        Map<String, String> roles = [:]
        roots.fragments.each { alias, declaration ->
            Class<?> expected = declaration.role == 'fact' ? Fact : FactProvider
            def type = Class.forName(declaration.type, false, loader).asSubclass(expected)
            PackageRendererLoader.requireRootSource(type, product.directory().resolve(declaration.jar), "fragment $alias")
            Root root = root(type, loader)
            if (root.keyed() != declaration.keyedBody())
                throw new IllegalArgumentException("Fragment '$alias' has no matching generated payload schema for its factory")
            fragments[alias] = root
            roles[alias] = declaration.role
        }
        Root stage = root(environment, loader)
        if (!stage.keyed()) throw new IllegalArgumentException('Environment requires a keyed factory')
        admitProvisions(environment, sources.environment(), false)
        (sources.shared() + sources.stage()).each { fragment ->
            Root selected = fragments[fragment.alias()]
            if (selected == null) throw new IllegalArgumentException("Unknown Operator fragment alias: ${fragment.alias()}")
            admitProvisions(selected.type(), fragment.source(), roles[fragment.alias()] == 'fact')
        }
        def override = sources.overlay() == null ? null : overlay(product, environment, loader)
        new OperationsModels(stage, fragments, roles, override)
    }

    private static void admitProvisions(Class<?> type, File source, boolean fact) {
        try {
            if (fact) ProvisionDeclarations.self(type)
            else ProvisionDeclarations.getters(type)
        } catch (PreparedProvisionFailure failure) {
            throw new FactPublicationFailure(failure.message, source.path, null, failure)
        }
    }

    /** Link without initialization to check the same compiled Builder contract during schema export. */
    static void verifyOverlay(PreparedProduct operator) {
        withOperatorLoader(operator) { loader ->
            try {
                def type = operator.metadata().rootType('environment', Environment, loader)
                PackageRendererLoader.requireRootSource(type, operator.role('environmentJar'), 'environmentJar')
                root(type, loader)
                overlay(operator, type, loader)
            } catch (PackagedSchemas.SchemaProblem failure) {
                throw failure
            } catch (Exception | LinkageError failure) {
                throw new PackageVerificationException('Cannot admit the compiled Environment stage overlay', failure)
            }
        }
    }

    /** Check the runtime roots for a template without running Package constructors or Model defaults. */
    static void verifyTemplateRoots(PreparedProduct operator, OperationsSources sources) {
        try {
            withOperatorLoader(operator) { loader -> admit(operator, loader, sources) }
        } catch (Exception | LinkageError | AssertionError failure) {
            throw new ModelRenderFailure(ModelRenderFailure.Stage.PACKAGE_LOADING, [], failure)
        }
    }

    private static <T> T withOperatorLoader(PreparedProduct operator, Closure<T> action) {
        URL[] urls = operator.jars().collect { it.toURI().toURL() } as URL[]
        new URLClassLoader(urls, OperationsModels.class.classLoader).withCloseable(action)
    }

    /** Complete the same Environment and effective inventory as render using only Operator JARs. */
    static List<String> validate(PreparedProduct operator, OperationsSources sources, Path checkout, String stageName) {
        def jars = operator.jars()
        withOperatorLoader(operator) { loader ->
            Thread thread = Thread.currentThread()
            ClassLoader previous = thread.contextClassLoader
            thread.contextClassLoader = loader
            def diagnostics = ModelValidationDiagnostics.capture()
            def stage = ModelRenderFailure.Stage.PACKAGE_LOADING
            try {
                def models = admit(operator, loader, sources)
                diagnostics.clear()
                stage = ModelRenderFailure.Stage.ENVIRONMENT_MODEL
                def environment = models.construct(sources, checkout, stageName, loader)
                stage = ModelRenderFailure.Stage.FACT_INVENTORY
                return environment.factInventory(sources.environment().absolutePath).facts.keySet().sort()
            } catch (Exception | LinkageError | AssertionError failure) {
                def facts = diagnostics.project(failure)
                if (facts.empty && stage == ModelRenderFailure.Stage.ENVIRONMENT_MODEL)
                    facts = AuthoredConversionDiagnostic.project(failure, loader, jars)
                throw new ModelRenderFailure(stage, facts, failure)
            } finally {
                diagnostics.close()
                thread.contextClassLoader = previous
            }
        }
    }

    private static Overlay overlay(PreparedProduct product, Class<?> environment, ClassLoader loader) {
        def members = PackagedSchemas.overlayMembers(product, product.descriptor().schema().roots.environment)
        Map<String, String> children = [:]
        members.each { name, child ->
            String storage = admitOverride(environment, loader, name, child)
            if (child) children[name] = storage
        }
        new Overlay(members, Map.copyOf(children))
    }

    Environment construct(OperationsSources sources, Path checkout, String stage, ClassLoader loader) {
        complete(sources, checkout, stage, loader, new FactInventory.Collector())
    }

    /**
     * Complete the selected Operations Models and inspect supported publications in the supplied class space.
     * @throws ModelRenderFailure if Package admission, Model completion or inventory collection fails
     */
    static FactInventory inspectInventory(PreparedProduct operator, OperationsSources sources, Path checkout,
                                          String stage, ClassLoader loader) {
        ModelInvocation.withLoader(loader, operator.jars()) { invocation ->
            admit(operator, loader, sources).inspectSelectedInventory(sources, checkout, stage, invocation)
        }
    }

    @groovy.transform.PackageScope
    FactInventory inspectSelectedInventory(OperationsSources sources, Path checkout, String stage, ModelInvocation invocation) {
        invocation.startEnvironment()
        def selected = complete(sources, checkout, stage, invocation.loader, FactInventory.Collector.forInspection(false))
        invocation.startInventory()
        selected.inspectFactInventory(origin(checkout, sources.environment()))
    }

    private Environment complete(OperationsSources sources, Path checkout, String stage, ClassLoader loader,
                                 FactInventory.Collector collector) {
        sources.shared().each { fragment ->
            if (!fragment.replaces().empty) throw new IllegalArgumentException('Only stage fragments can replace shared Facts')
            def contribution = contribution(fragment)
            collector.shared(origin(checkout, fragment.source()), contribution.entries(), contribution.group())
        }
        sources.stage().each { fragment ->
            def contribution = contribution(fragment)
            def replacement = fragment.replacementSource()
            collector.stage(origin(checkout, fragment.source()), contribution.entries(), fragment.replaces(), contribution.group(),
                replacement == null ? null : origin(checkout, replacement.file()), replacement?.members() ?: [])
        }
        File baseFile = sources.environment()
        File overlayFile = sources.overlay()
        String baseOrigin = origin(checkout, baseFile)
        if (!ModelFileLoader.isYaml(baseFile)) {
            if (overlayFile != null) throw new IllegalArgumentException('An overlay requires a YAML Environment')
            return ModelFileLoader.loadKeyed(environment.type(), baseFile, stage, loader,
                [externalFacts: collector.finish(baseOrigin)]) as Environment
        }
        Map base = ModelFileLoader.readYaml(baseFile)
        requireUnkeyedPayload(environment, base, baseFile)
        if (base.containsKey('externalFacts'))
            throw new OperationsSourceFailure(baseFile, 'externalFacts', 'Reserved Environment LINK')
        if (overlayFile == null)
            return ModelFileLoader.fromMap(environment.type(), base, baseFile.absolutePath, stage,
                [externalFacts: collector.finish(baseOrigin)]) as Environment

        Map input = ModelFileLoader.readYaml(overlayFile)
        Map<String, String> inlineSources = [:]
        input.each { name, value ->
            if (!override.members.containsKey(name))
                throw new OperationsSourceFailure(overlayFile, name, 'Member is not a declared stage override')
            if (override.members[name]) {
                if (!(value instanceof Map))
                    throw new OperationsSourceFailure(overlayFile, name, 'Owned child requires a complete mapping')
                if (base.containsKey(name))
                    throw new OperationsSourceFailure(overlayFile, name, 'Owned child also occurs in the base Environment', baseFile)
                inlineSources[override.childMembers[name]] = origin(checkout, overlayFile)
            } else if (value == null || value instanceof Map || value instanceof Collection) {
                throw new OperationsSourceFailure(overlayFile, name, 'Overlay requires a scalar value')
            }
        }
        def inventory = collector.finish(baseOrigin, inlineSources)
        def childSlots = override.childMembers
        ModelFileLoader.fromMap(environment.type(), base, baseFile.absolutePath, stage, [externalFacts: inventory]) {
            KlumBuilder builder = delegate as KlumBuilder
            childSlots.each { name, storage ->
                if (input.containsKey(name) && InvokerHelper.getProperty(builder, storage) != null)
                    throw new OperationsSourceFailure(overlayFile, name, 'Owned child is already present on the active Environment Builder', baseFile)
            }
            builder.applyStruct(input, overlayFile.absolutePath)
        } as Environment
    }

    static String origin(Path checkout, File source) {
        Path root = checkout.toAbsolutePath().normalize()
        Path path = source.toPath().toAbsolutePath().normalize()
        (path.startsWith(root) ? root.relativize(path) : path).toString().replace(File.separatorChar, '/' as char)
    }

    private Contribution contribution(OperationsSources.Fragment fragment) {
        Root root = fragments[fragment.alias()]
        if (root == null) throw new IllegalArgumentException("Unknown Operator fragment alias: ${fragment.alias()}")
        boolean fact = roles[fragment.alias()] == 'fact'
        if ((fact || root.keyed()) != (fragment.key() != null))
            throw new OperationsSourceFailure(fragment.source(), null, 'Fragment key does not match the admitted root')
        Map payload = ModelFileLoader.readYaml(fragment.source())
        requireUnkeyedPayload(root, payload, fragment.source())
        def model = ModelFileLoader.fromMap(root.type(), payload, fragment.source().absolutePath,
            root.keyed() ? fragment.key() : null)
        if (model.getClass() != root.type())
            throw new OperationsSourceFailure(fragment.source(), null, 'Loaded fragment Class differs from its admitted root')
        if (fact) return new Contribution([FactEntry.model(fragment.key(), model as Fact, [])], null)
        def group = model as FactProvider
        new Contribution(group.factEntries(), group)
    }

    private static void requireUnkeyedPayload(Root root, Map input, File file) {
        if (root.keyed() && input.containsKey(root.keyMember()))
            throw new OperationsSourceFailure(file, root.keyMember(), 'Root key comes from the Operations selection')
    }

    private static Root root(Class<?> type, ClassLoader loader) {
        if (type.interface || Modifier.isAbstract(type.modifiers))
            throw new IllegalArgumentException("Operations root requires a concrete Klum Schema: ${type.name}")
        Class<?> factory = type.getField('Create').type
        Class<?> builder = builder(type, loader)
        def schema = builder.getAnnotation(GeneratedInput.Schema)
        boolean keyed = KlumKeyedModelObject.isAssignableFrom(type)
        Class<?>[] parameters = (keyed ? [String, Map, String] : [Map, String]) as Class<?>[]
        if (schema == null || !KlumFactory.BuilderFactoryProvider.isAssignableFrom(factory) ||
                factory.getMethod('FromStruct', parameters).returnType != type ||
                [factory, builder].any { it.protectionDomain.codeSource.location != type.protectionDomain.codeSource.location })
            throw new IllegalArgumentException("Operations root requires its own generated Struct factory and Builder: ${type.name}")
        def keyMetadata = builder.methods.findResult { it.getAnnotation(GeneratedInput.Key) }
        new Root(type, keyed, keyMetadata?.rename() ?: schema.key())
    }

    private static Class<?> builder(Class<?> type, ClassLoader loader) {
        Class.forName(type.name + '_DSL$Builder', false, loader)
    }

    private static String admitOverride(Class<?> environment, ClassLoader loader, String name, boolean child) {
        Class<?> builder = builder(environment, loader)
        def property = builder.methods.find { method ->
            def metadata = method.getAnnotation(GeneratedInput.Field)
            metadata != null && !metadata.ignored() && !metadata.rawData() && metadata.converterCount() == 0 &&
                metadata.alternativeCount() == 0 && (metadata.rename() ?: metadata.value()) == name
        }
        if (property == null)
            throw new IllegalArgumentException("Stage override '$name' has no ordinary generated Struct property")
        def member = property.getAnnotation(GeneratedInput.Field).value()
        String role = child ? 'OWNED_OBJECT' : 'PROPERTY'
        boolean command = builder.methods.any { method ->
            def selection = method.getAnnotation(GeneratedInput.Selection)
            selection?.field() == member && selection.role() == role
        }
        java.lang.reflect.Field field = null
        for (Class<?> type = environment; type != null && type != Object && field == null; type = type.superclass)
            field = type.declaredFields.find { it.name == member }
        if (field == null || field.getAnnotation(Key) != null ||
            field.getAnnotation(com.blackbuild.klum.ast.Field)?.value() == FieldType.LINK ||
            (child ? !command || root(field.type, loader).keyed() : !command))
            throw new IllegalArgumentException("Stage override '$name' has no supported generated Builder command")
        member
    }
}
