// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL

import java.lang.reflect.Modifier
import java.util.jar.JarFile

/**
 * Minimal mapping from logical Package model roles to JVM schema classes.
 *
 * <p>Roles remain strings because the public role vocabulary and serialized
 * metadata format are still open. Input files use a role such as
 * {@code application} or {@code environment}; they do not contain JVM class
 * names themselves.</p>
 */
class PackageMetadata {
    static final String DESCRIPTOR_PATH = 'META-INF/schelm/package.properties'

    /** Stable logical identifier of the ScHelm Package. */
    final String id

    /** Immutable role-to-class-name mapping supplied by Package metadata. */
    final Map<String, String> modelClasses

    /** Selected metadata version: thin compile-artifact identity or authoritative outer Package identity. */
    final String version
    final String renderEntryPoint

    PackageMetadata(String id, Map<String, String> modelClasses, String version = null, String renderEntryPoint = null) {
        this.id = Objects.requireNonNull(id)
        this.modelClasses = Collections.unmodifiableMap(new LinkedHashMap<>(modelClasses))
        this.version = version
        this.renderEntryPoint = renderEntryPoint
    }

    /** Reads only the explicitly selected JAR or unpacked Package directory. */
    static PackageMetadata fromPackage(File artifact) {
        Objects.requireNonNull(artifact, 'package artifact')
        Properties descriptor = new Properties()
        try {
            if (artifact.isDirectory()) {
                File source = new File(artifact, DESCRIPTOR_PATH)
                if (!source.isFile()) throw new IllegalArgumentException("Missing Package descriptor: $source")
                source.withReader('UTF-8') { descriptor.load(it) }
            } else {
                if (!artifact.isFile()) throw new IllegalArgumentException("Missing Package artifact: $artifact")
                new JarFile(artifact).withCloseable { jar ->
                    def entry = jar.getJarEntry(DESCRIPTOR_PATH)
                    if (entry == null) throw new IllegalArgumentException("Missing $DESCRIPTOR_PATH in $artifact")
                    jar.getInputStream(entry).withReader('UTF-8') { descriptor.load(it) }
                }
            }
        } catch (IOException failure) {
            throw new IllegalArgumentException("Cannot read Package descriptor from $artifact", failure)
        }
        ['id', 'version'].each { key ->
            if (!descriptor.getProperty(key)?.trim()) {
                throw new IllegalArgumentException("Package descriptor in $artifact needs '$key'")
            }
        }
        Map<String, String> roots = [:]
        ['application', 'environment'].each { role ->
            String key = "${role}Type"
            if (descriptor.containsKey(key)) {
                String name = descriptor.getProperty(key).trim()
                if (!name) throw new IllegalArgumentException("Empty '$key' in Package descriptor $artifact")
                roots[role] = name
            }
        }
        if (roots.isEmpty()) throw new IllegalArgumentException("No root types in Package descriptor $artifact")
        new PackageMetadata(descriptor.getProperty('id'), roots, descriptor.getProperty('version'),
            descriptor.getProperty('renderEntryPoint')?.trim())
    }

    /**
     * Resolves the schema class assigned to a logical model role.
     *
     * @throws IllegalArgumentException if the Package does not declare the role
     */
    Class<?> modelType(String role, ClassLoader loader = this.class.classLoader) {
        String className = modelClasses[role]
        if (className == null) {
            throw new IllegalArgumentException("Package '$id' has no model mapping for role '$role'")
        }
        try {
            Class.forName(className, false, loader)
        } catch (ClassNotFoundException failure) {
            throw new IllegalArgumentException("Package '$id' cannot load $role type '$className'", failure)
        }
    }

    /** Validates the Package-selected target before constructing a Model. */
    Class<?> rootType(String role, Class<?> base, ClassLoader loader = this.class.classLoader) {
        Class<?> target = modelType(role, loader)
        if (!base.isAssignableFrom(target) || target.getAnnotation(DSL) == null ||
            target.isInterface() || Modifier.isAbstract(target.modifiers)) {
            throw new IllegalArgumentException(
                "Package '$id' $role type '${target.name}' must be a concrete DSL subtype of '${base.name}'"
            )
        }
        target
    }
}
