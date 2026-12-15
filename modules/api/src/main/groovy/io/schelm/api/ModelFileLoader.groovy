// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.runtime.KlumBuilder
import com.blackbuild.klum.ast.runtime.KlumFactory
import org.codehaus.groovy.runtime.InvokerHelper

/** Loose Groovy and YAML input using the selected Schema's ordinary construction lifecycle. */
final class ModelFileLoader {
    private ModelFileLoader() {}

    static <T> T load(Class<T> schema, File source, Map<String, ?> context = [:], Closure<?> overrides = null,
                      ClassLoader loader = schema.classLoader) {
        requireSource(source)
        Map<String, ?> links = linkedContext(schema, context)
        Map<String, ?> seedContext = context.findAll { name, value -> value != null || !links.containsKey(name) }
        if (isYaml(source)) {
            String key = schema.Create instanceof KlumFactory.Keyed ? source.name.substring(0, source.name.lastIndexOf('.')) : null
            return fromMap(schema, readYaml(source), source.absolutePath, key, context, overrides)
        }
        if (!source.name.endsWith('.groovy')) {
            throw new IllegalArgumentException("Unsupported model input '${source.absolutePath}'; use .groovy, .yaml or .yml")
        }
        if (overrides != null) {
            T input = recipe(schema, source, loader)
            T result = schema.Template.With(input) {
                ModelFileLoader.create(schema, source, seedContext, overrides)
            } as T
            requireContext(result, links, source.absolutePath)
            return result
        }
        if (context.isEmpty()) return schema.Create.From(source, null, loader) as T
        T seed = schema.Create.Template.With(seedContext) as T
        T result = schema.Template.With(seed) {
            schema.Create.From(source, null, loader)
        } as T
        requireContext(result, links, source.absolutePath)
        result
    }

    /** Source-named YAML through the same decoder and one construction lifecycle as File input. */
    static <T> T loadYaml(Class<T> schema, String text, String sourceName, String key,
                          Map<String, ?> context = [:], Closure<?> overrides = null) {
        fromMap(schema, readYaml(text, sourceName), sourceName, key, context, overrides)
    }

    /** Explicit root identity; context LINKs are seeded before authored Struct commands. */
    static <T> T fromMap(Class<T> schema, Map input, String sourceName, String key,
                         Map<String, ?> context = [:], Closure<?> overrides = null) {
        Objects.requireNonNull(sourceName, 'source name')
        Objects.requireNonNull(input, 'model input')
        def factory = schema.Create
        boolean keyed = factory instanceof KlumFactory.Keyed
        if (keyed ? key == null : key != null)
            throw new IllegalArgumentException(keyed ? 'Keyed Schema requires an explicit root key' : 'Unkeyed Schema requires a null root key')
        Map<String, ?> links = linkedContext(schema, context)
        Set reserved = input.keySet().intersect(links.keySet())
        if (!reserved.empty) {
            String member = reserved.sort().first().replace('~', '~0').replace('/', '~1')
            throw new IllegalArgumentException("${sourceName}#/$member: reserved context members: ${reserved.sort()}")
        }
        Map ordinaryContext = context.findAll { name, value -> !links.containsKey(name) }
        Closure construction = {
            if (keyed) return factory.FromStruct(key, input, sourceName, contextOverlay(ordinaryContext, overrides)) as T
            factory.FromStruct(input, sourceName, contextOverlay(ordinaryContext, overrides)) as T
        }
        T result = links.isEmpty() ? construction.call() as T : schema.Template.With(
            schema.Create.Template.With(links.findAll { name, value -> value != null }), construction) as T
        requireContext(result, links, sourceName)
        result
    }

    /** Defers completion when a caller still needs to supply context or overrides. */
    static <T> T recipe(Class<T> schema, File source, ClassLoader loader = schema.classLoader) {
        requireSource(source)
        if (isYaml(source)) {
            throw new IllegalArgumentException("YAML input '${source.absolutePath}' must be applied to an active Builder; use load")
        }
        schema.Create.Template.From(source, loader) as T
    }

    /**
     * Fixed Operations workflow: copy one selected completed base, then apply its YAML overrides.
     * The typed input Schema fixes child types; this does not define general file layering or merge rules.
     */
    static <T> T loadEnvironmentOverrides(Class<T> schema, EnvironmentDefinition base, File source) {
        Objects.requireNonNull(base, 'sourceEnvironments')
        Map input = readYaml(source)
        if (input.keySet() != (['environments'] as Set) || !(input.environments instanceof Map)) {
            throw new IllegalArgumentException("${source.absolutePath}: expected only an 'environments' map")
        }
        Map entries = input.environments
        entries.each { name, values ->
            if (!(name instanceof String) || !(values instanceof Map)) {
                throw new IllegalArgumentException("${source.absolutePath}: each Environment needs a String instance key and a mapping")
            }
            if (!base.environments.containsKey(name)) {
                throw new IllegalArgumentException(
                    "${source.absolutePath}: unknown base Environment '$name'. Available: ${base.environments.keySet().sort()}"
                )
            }
        }
        schema.Create.With(sourceEnvironments: base) {
            def root = delegate
            entries.each { name, values ->
                root.environment(name) {
                    copyFrom base.environments[name]
                    String location = source.absolutePath + '#/environments/' + name.replace('~', '~0').replace('/', '~1')
                    (delegate as KlumBuilder).applyStruct(values, location)
                }
            }
        } as T
    }

    /** One composition path for declared typed roots, preserving the original completed source. */
    static <T> T composeEnvironments(Class<T> schema, EnvironmentDefinition base, File source) {
        Objects.requireNonNull(base, 'sourceEnvironments')
        if (isYaml(source)) return loadEnvironmentOverrides(schema, base, source)
        load(schema, source, [sourceEnvironments: base])
    }

    static boolean isYaml(File source) {
        Objects.requireNonNull(source, 'model source')
        source.name.endsWith('.yaml') || source.name.endsWith('.yml')
    }

    static Map readYaml(File source) {
        requireSource(source)
        StructuredFileReader.read(source, false)
    }

    /** Reads one structured mapping from a caller-owned YAML string. */
    static Map<String, Object> readYaml(String text, String sourceName) {
        StructuredFileReader.read(text, sourceName, false)
    }

    /** Standalone declared checkout data, never executable Groovy or a target fragment. */
    static Map readData(File source) {
        requireSource(source)
        if (isYaml(source)) return readYaml(source)
        if (source.name.endsWith('.json')) return StructuredFileReader.read(source, true)
        throw new IllegalArgumentException("${source.absolutePath}: declared data requires .yaml, .yml or .json")
    }

    static <T> T loadData(Class<T> schema, File source) {
        schema.Create.FromStruct(readData(source), source.absolutePath) as T
    }

    private static void requireContext(Object result, Map<String, ?> context, String sourceName) {
        context.each { name, expected ->
            Object actual = InvokerHelper.getProperty(result, name)
            if (expected == null ? actual != null : !expected.is(actual))
                throw new IllegalArgumentException("${sourceName}: reserved context '$name' was replaced or defaulted")
        }
    }

    private static Map<String, ?> linkedContext(Class<?> schema, Map<String, ?> context) {
        context.findAll { name, value ->
            java.lang.reflect.Field field = null
            for (Class<?> type = schema; type != null && type != Object && field == null; type = type.superclass) {
                field = type.declaredFields.find { it.name == name }
            }
            field?.getAnnotation(com.blackbuild.klum.ast.Field)?.value() == com.blackbuild.klum.ast.FieldType.LINK
        }
    }

    private static <T> T create(Class<T> schema, File source, Map<String, ?> context, Closure<?> input) {
        def factory = schema.Create
        if (factory instanceof KlumFactory.Keyed) {
            String key = source.name.substring(0, source.name.lastIndexOf('.'))
            return factory.With(context, key, input) as T
        }
        factory.With(context, input) as T
    }

    /** Caller-owned context and deployment overrides follow input, before its single lifecycle tail. */
    private static Closure<?> contextOverlay(Map<String, ?> context, Closure<?> overrides) {
        { ->
            def target = delegate
            context.each { name, value -> InvokerHelper.invokeMethod(target, name, [value] as Object[]) }
            if (overrides != null) {
                Closure configured = overrides.rehydrate(target, overrides.owner, overrides.thisObject)
                configured.resolveStrategy = Closure.DELEGATE_ONLY
                configured.call()
            }
        }
    }

    private static void requireSource(File source) {
        Objects.requireNonNull(source, 'model source')
        if (!source.isFile()) throw new IllegalArgumentException("Missing model input: ${source.absolutePath}")
    }
}
