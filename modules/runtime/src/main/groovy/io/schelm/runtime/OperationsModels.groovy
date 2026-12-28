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
import io.schelm.api.ModelFileLoader
import io.schelm.distribution.PackagedSchemas
import io.schelm.distribution.PreparedProduct

import java.lang.reflect.Modifier

/** Admits compiled Operations roots, then completes the selected original documents. */
final class OperationsModels {
    private record Root(Class<?> type, boolean keyed, String keyMember) {}
    record Completed(Environment environment, Map<String, String> inlineSources) {}
    private final Root environment
    private final Map<String, Root> fragments
    private final Map<String, String> roles
    private final Map<String, Boolean> overrides
    private final Map<String, String> childMembers

    private OperationsModels(Root environment, Map<String, Root> fragments, Map<String, String> roles,
                             Map<String, Boolean> overrides, Map<String, String> childMembers) {
        this.environment = environment
        this.fragments = fragments
        this.roles = roles
        this.overrides = overrides
        this.childMembers = childMembers
    }

    static OperationsModels admit(PreparedProduct product, Class<?> environment, ClassLoader loader, OperationsSources sources) {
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
        def overrides = sources.overlay() == null ? [:] : PackagedSchemas.overlayMembers(product, roots.environment)
        Map<String, String> childMembers = [:]
        overrides.each { name, child ->
            String storage = admitOverride(environment, loader, name, child)
            if (child) childMembers[name] = storage
        }
        new OperationsModels(stage, fragments, roles, overrides, childMembers)
    }

    Completed construct(OperationsSources sources, String stage, ClassLoader loader) {
        def collector = new FactInventory.Collector()
        sources.shared().each { fragment ->
            if (!fragment.replaces().empty) throw new IllegalArgumentException('Only stage fragments can replace shared Facts')
            collector.shared(fragment.source().absolutePath, entries(fragment))
        }
        sources.stage().each { fragment ->
            collector.stage(fragment.source().absolutePath, entries(fragment), fragment.replaces())
        }
        File baseFile = sources.environment()
        File overlayFile = sources.overlay()
        Map<String, ?> context = [externalFacts: collector.finish()]
        if (!ModelFileLoader.isYaml(baseFile)) {
            if (overlayFile != null) throw new IllegalArgumentException('An overlay requires a YAML Environment')
            Environment model = ModelFileLoader.loadKeyed(environment.type(), baseFile, stage, loader, context) as Environment
            return new Completed(model, [:])
        }
        Map base = ModelFileLoader.readYaml(baseFile)
        requireUnkeyedPayload(environment, base, baseFile)
        if (base.containsKey('externalFacts'))
            throw new OperationsSourceFailure(baseFile, 'externalFacts', 'Reserved Environment LINK')
        if (overlayFile == null) {
            Environment model = ModelFileLoader.fromMap(environment.type(), base, baseFile.absolutePath, stage, context) as Environment
            return new Completed(model, [:])
        }
        Map overlay = ModelFileLoader.readYaml(overlayFile)
        Map<String, String> inlineSources = [:]
        overlay.each { name, value ->
            if (!overrides.containsKey(name))
                throw new OperationsSourceFailure(overlayFile, name, 'Member is not a declared stage override')
            if (overrides[name]) {
                if (!(value instanceof Map))
                    throw new OperationsSourceFailure(overlayFile, name, 'Owned child requires a complete mapping')
                if (base.containsKey(name))
                    throw new OperationsSourceFailure(overlayFile, name, 'Owned child also occurs in the base Environment', baseFile)
                inlineSources[childMembers[name]] = overlayFile.absolutePath
            } else if (value == null || value instanceof Map || value instanceof Collection) {
                throw new OperationsSourceFailure(overlayFile, name, 'Overlay requires a scalar value')
            }
        }
        Environment model = ModelFileLoader.fromMap(environment.type(), base, baseFile.absolutePath, stage, context) {
            (delegate as KlumBuilder).applyStruct(overlay, overlayFile.absolutePath)
        } as Environment
        new Completed(model, Map.copyOf(inlineSources))
    }

    private Iterable<FactEntry> entries(OperationsSources.Fragment fragment) {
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
        fact ? [new FactEntry(fragment.key(), model as Fact, [])] : (model as FactProvider).factEntries()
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
