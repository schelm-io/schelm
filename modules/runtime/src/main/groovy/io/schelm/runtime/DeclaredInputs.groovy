// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.runtime.KlumBuilder
import groovy.transform.PackageScope
import io.schelm.api.Application
import io.schelm.api.ModelFileLoader
import io.schelm.distribution.PreparedProduct
import java.lang.reflect.Modifier
import java.nio.file.Path
import org.codehaus.groovy.runtime.InvokerHelper
import static io.schelm.runtime.DeclaredInputFailure.Kind.*

/** Fixed declared-data admission and construction; contains no adapter dispatch. */
final class DeclaredInputs {
    /** Existing Package source includes its verified archive pin; absent inputs retain null source/format. */
    record Dependency(String name, String packageId, String packageVersion, String packageSource,
                      String type, String definingJar, Path source, String format) {}
    /** Both values are immutable and available before Application construction. */
    record Construction(List<Dependency> dependencies, Map<String, Object> context) {}
    private final PreparedProduct product
    private final Map<String, java.lang.reflect.Field> links

    private DeclaredInputs(PreparedProduct product, Map<String, java.lang.reflect.Field> links) {
        this.product = product
        this.links = Collections.unmodifiableMap(new LinkedHashMap<>(links))
    }

    /** Admit all trusted declaration contracts before inspecting checkout selections. */
    static DeclaredInputs admit(PreparedProduct product, Class<?> application, ClassLoader loader) {
        Map declarations = product.descriptor().inputs()
        Map<String, java.lang.reflect.Field> links = [:]
        declarations.each { name, declaration ->
            Class<?> type = Class.forName(declaration.type, false, loader)
            if (type.getAnnotation(DSL) == null || type.interface || Modifier.isAbstract(type.modifiers) ||
                    fields(type).any { it.getAnnotation(Key) != null })
                throw new IllegalArgumentException("Input '$name' requires a concrete unkeyed Klum Schema")
            PackageRendererLoader.requireRootSource(type, product.directory().resolve(declaration.jar), "inputs.${name}.jar")
            def field = fields(application).find { it.name == name }
            if (field == null || Modifier.isStatic(field.modifiers) || field.type != type ||
                    field.getAnnotation(com.blackbuild.klum.ast.Field)?.value() != FieldType.LINK)
                throw new IllegalArgumentException("Input '$name' requires a same-named direct LINK of exact type '${type.name}'")
            if (!declaration.required && field.getAnnotation(Required) != null)
                throw new IllegalArgumentException("Optional input '$name' cannot bind a required LINK")
            if ([com.blackbuild.klum.ast.Default, com.blackbuild.klum.ast.layer3.LinkTo,
                    com.blackbuild.klum.ast.layer3.AutoCreate].any { field.getAnnotation(it) != null })
                throw new IllegalArgumentException("Declared input '$name' cannot have automatic field defaults or resolution")
            links[name] = field
        }
        new DeclaredInputs(product, links)
    }

    @PackageScope
    List<java.lang.reflect.Field> scopedLinks() { List.copyOf(links.values()) }

    void bind(KlumBuilder<?> builder, Map<String, Object> context) {
        links.each { name, field ->
            // Select the LINK setter by its exact Model parameter, even when the argument is null.
            def setter = builder.getClass().getMethod(name, field.type)
            setter.invoke(builder, [context.get(name)] as Object[])
        }
    }

    String changedBinding(Application completed, Map<String, Object> context) {
        links.find { name, field ->
            field.setAccessible(true)
            Object expected = context.get(name)
            Object actual = field.get(completed)
            Object exposed = InvokerHelper.getProperty(completed, name)
            expected !== actual || expected !== exposed
        }?.key
    }

    Construction construct(Path checkout, Map<String, String> selections) {
        Map declarations = product.descriptor().inputs()
        Set unknown = selections.keySet() - links.keySet()
        if (!unknown.empty) {
            String name = unknown.sort().first()
            throw new DeclaredInputFailure(UNKNOWN_SELECTION, name, null, links.keySet().sort(), new IllegalArgumentException(
                "Unknown models.inputs declaration '$name'; allowed: ${links.keySet().sort()}"))
        }
        links.keySet().each { name ->
            if (!selections.containsKey(name) && declarations[name].required)
                throw new DeclaredInputFailure(REQUIRED_SELECTION, name, null, new IllegalArgumentException("Missing required models.inputs.$name"))
        }
        // All name/requiredness checks precede path, format and access checks; all precede construction.
        Map<String, File> sources = [:]
        selections.each { name, value ->
            try {
                if (value == null || value.isBlank() || Path.of(value).isAbsolute() || value ==~ /^[A-Za-z][A-Za-z0-9+.-]*:.*/)
                    throw new IllegalArgumentException('Expected an explicit relative local file')
                Path relative = Path.of(value)
                if (relative.any { it.toString() == '..' })
                    throw new IllegalArgumentException('Input path must stay inside the checkout')
                sources[name] = checkout.toAbsolutePath().resolve(relative).normalize().toFile()
            } catch (IllegalArgumentException failure) {
                throw new DeclaredInputFailure(SOURCE_SELECTION, name, null, failure)
            }
        }
        links.keySet().each { name ->
            File source = sources[name]
            if (source != null) {
                if (!ModelFileLoader.isYaml(source) && !source.name.endsWith('.json'))
                    throw new DeclaredInputFailure(FORMAT, name, source, new IllegalArgumentException("Declared data requires .yaml, .yml or .json"))
                if (!source.isFile() || !source.canRead())
                    throw new DeclaredInputFailure(SOURCE_ACCESS, name, source, new java.nio.file.NoSuchFileException(source.toString()))
                if (!source.toPath().toRealPath().startsWith(checkout.toRealPath()))
                    throw new DeclaredInputFailure(SOURCE_SELECTION, name, source, new IllegalArgumentException('Input alias escapes the checkout'))
            }
        }
        List<Dependency> dependencies = links.collect { name, field ->
            File source = sources[name]
            new Dependency(name, product.descriptor().id(), product.descriptor().version(), product.source(),
                field.type.name, declarations[name].jar, source?.toPath(),
                source == null ? null : ModelFileLoader.isYaml(source) ? 'yaml' : 'json')
        }.asImmutable()
        Map<String, Object> context = [:]
        links.each { name, field ->
            try { context[name] = sources[name] == null ? null : ModelFileLoader.loadData(field.type, sources[name]) }
            catch (Exception | LinkageError | AssertionError failure) { throw new DeclaredInputFailure(CONSTRUCTION, name, sources[name], failure) }
        }
        new Construction(dependencies, Collections.unmodifiableMap(context))
    }

    private static List<java.lang.reflect.Field> fields(Class<?> type) {
        List<java.lang.reflect.Field> result = []
        for (Class<?> current = type; current != null && current != Object; current = current.superclass)
            result.addAll(current.declaredFields.findAll { !it.synthetic })
        result
    }
}
