// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import com.blackbuild.klum.ast.runtime.KlumBuilder;
import com.blackbuild.klum.ast.runtime.KlumFactory;
import com.blackbuild.klum.ast.runtime.KlumKeyedModelObject;
import com.blackbuild.klum.ast.runtime.internal.InternalKlumBuilder;
import io.schelm.api.Application;
import io.schelm.api.Application_DSL;
import io.schelm.distribution.PackagedSchemas;
import io.schelm.distribution.PreparedProduct;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Reserved root names and original generated property for the release-owned Application version.
 * The service resource is the original root schema for an unkeyed Application and its keyless
 * body for a keyed Application. A keyed Package without a declared body has no service resource.
 */
public record ManagedMember(Set<String> rootNames, String schemaResource, String schemaProperty,
                            String serviceSchemaResource) {
    public static final String DECLARATION = "io.schelm.api.Application#version";
    private static final Field VERSION_FIELD = versionField();

    private record NativeVersion(String property, Set<String> competingNames) {}

    public ManagedMember {
        rootNames = Set.copyOf(rootNames);
    }

    static ManagedMember read(PreparedProduct product, Class<?> root, ScopedRootCommands.Reserved reserved)
            throws ReflectiveOperationException {
        if (!ScopedRootCommands.COMPILER.equals(KlumFactory.class.getPackage().getImplementationVersion()))
            throw invalid("Managed version requires KlumAST runtime " + ScopedRootCommands.COMPILER);
        PackageRendererLoader.requireRootSource(root, product.role("applicationJar"), "applicationJar");
        Class<?> builder = PackageModelTypes.structBuilder(root, root.getClassLoader());
        factoryType(root);
        var writer = Application_DSL.Builder.class.getMethod("version", String.class);
        var ordinary = property(root, builder, writer, "read");
        var template = property(root, builder, writer, "readTemplate");
        if (!ordinary.equals(template))
            throw invalid("Ordinary and Template managed version names differ");
        var names = new LinkedHashSet<>(reserved.version());
        names.add(ordinary.property());
        var claimed = new LinkedHashSet<>(names);
        claimed.addAll(reserved.links());
        for (String name : claimed) {
            if (ordinary.competingNames().contains(name))
                throw invalid("Competing native writer for reserved root name '" + name + "'");
        }
        boolean keyed = KlumKeyedModelObject.class.isAssignableFrom(root);
        String schema = PackagedSchemas.verifyManagedRoot(product, builder.getName(), keyed, ordinary.property(), DECLARATION);
        var schemas = product.descriptor().schema().getRoots().getApplication().getSchemas();
        String body = root.getName() + ".builder-body.schema.json";
        String service = keyed ? (schemas.contains(body) ? body : null) : schema;
        return new ManagedMember(names, schema, ordinary.property(), service);
    }

    static KlumFactory<?> factory(Class<?> root) throws ReflectiveOperationException {
        Class<?> original = factoryType(root);
        Object factory = root.getField("Create").get(null);
        if (!(factory instanceof KlumFactory<?> token) || token.getClass() != original || token.getModelType() != root)
            throw invalid("Factory token differs from the original generated Application Factory");
        return token;
    }

    private static Class<?> factoryType(Class<?> root) throws ReflectiveOperationException {
        var type = Class.forName(root.getName() + "$_Factory", false, root.getClassLoader()).asSubclass(KlumFactory.class);
        if (!root.getField("Create").getType().isAssignableFrom(type)
                || type.getClassLoader() != root.getClassLoader()
                || !root.getProtectionDomain().getCodeSource().equals(type.getProtectionDomain().getCodeSource()))
            throw invalid("Factory implementation differs from the original generated Application Factory");
        return type;
    }

    static void bind(KlumBuilder<?> root, Class<?> type, String value) {
        if (!(root instanceof InternalKlumBuilder<?> generated) || generated.getModelType() != type)
            throw invalid("Initializer received a different Application root Builder");
        ((Application_DSL.Builder<?>) root).version(value);
    }

    static boolean matches(Application completed, String value) throws ReflectiveOperationException {
        return value.equals(VERSION_FIELD.get(completed)) && value.equals(completed.getVersion());
    }

    private static Field versionField() {
        try {
            return accessible(Application.class.getDeclaredField("version"));
        } catch (NoSuchFieldException failure) {
            throw new IllegalStateException("Cannot find the inherited Application version field", failure);
        }
    }

    // RC.2 owns this internal reader. The documented schema projector calls the same resolver,
    // but its JSON omits the loader-local writer and Template plan. Keep this use pinned and fail closed.
    private static NativeVersion property(Class<?> root, Class<?> builder, Method writer, String operation)
            throws ReflectiveOperationException {
        var resolver = Class.forName("com.blackbuild.klum.ast.runtime.internal.InputContractResolver",
                false, KlumFactory.class.getClassLoader());
        Object plan = accessible(resolver.getDeclaredMethod(operation, Class.class))
                .invoke(accessible(resolver.getDeclaredConstructor()).newInstance(), root);
        if (fact(plan, "model") != root || fact(plan, "contract") != builder)
            throw invalid("Native Struct contract does not belong to the selected Application Builder");
        var entries = (Map<?, ?>) fact(plan, "entries");
        for (var entry : entries.entrySet()) {
            Object value = entry.getValue();
            if (!DECLARATION.equals(fact(value, "source"))) continue;
            if (!writer.equals(fact(value, "dispatch")) || fact(value, "contract") != writer.getDeclaringClass()
                    || !"PROPERTY".equals(fact(value, "role").toString())
                    || !Boolean.TRUE.equals(fact(value, "rawInputRequired"))
                    || Boolean.TRUE.equals(accessible(plan.getClass().getDeclaredMethod("fixedDefault", value.getClass()))
                            .invoke(plan, value))
                    || !entry.getKey().equals(fact(value, "externalName")))
                throw invalid("Native Struct contract does not expose the original inherited version property");
            String name = (String) entry.getKey();
            return new NativeVersion(name, competingNames(plan, entries, name));
        }
        throw invalid("Original inherited version property is missing, excluded or ambiguous");
    }

    private static Set<String> competingNames(Object plan, Map<?, ?> entries, String version)
            throws ReflectiveOperationException {
        var names = new LinkedHashSet<String>();
        for (Object name : entries.keySet()) names.add((String) name);
        names.remove(version);
        var key = fact(plan, "key");
        if (key != null && !Boolean.TRUE.equals(fact(key, "ignored")))
            names.add((String) fact(key, "externalName"));
        for (Object rejection : (Iterable<?>) fact(plan, "rejections")) {
            String collision = (String) fact(rejection, "collisionName");
            if (collision != null) names.add(collision);
        }
        return Set.copyOf(names);
    }

    private static Object fact(Object target, String name) throws ReflectiveOperationException {
        return accessible(target.getClass().getDeclaredMethod(name)).invoke(target);
    }

    private static <T extends AccessibleObject> T accessible(T member) {
        if (!member.trySetAccessible()) throw invalid("Cannot read the pinned RC.2 Struct contract");
        return member;
    }

    private static IllegalArgumentException invalid(String reason) {
        return new IllegalArgumentException(reason + ": " + DECLARATION);
    }
}
