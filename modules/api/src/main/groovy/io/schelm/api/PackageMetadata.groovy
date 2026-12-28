// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL

import java.lang.reflect.Modifier

/**
 * Minimal mapping from logical Package model roles to JVM schema classes.
 *
 * <p>Roles remain strings because the public role vocabulary and serialized
 * metadata format are still open. Input files use a role such as
 * {@code application} or {@code environment}; they do not contain JVM class
 * names themselves.</p>
 */
class PackageMetadata {
    /** Stable logical identifier of the ScHelm Package. */
    final String id

    /** Immutable role-to-class-name mapping supplied by Package metadata. */
    final Map<String, String> modelClasses

    /** Authoritative outer Package version. */
    final String version
    final String renderEntryPoint

    PackageMetadata(String id, Map<String, String> modelClasses, String version = null, String renderEntryPoint = null) {
        this.id = Objects.requireNonNull(id)
        this.modelClasses = Collections.unmodifiableMap(new LinkedHashMap<>(modelClasses))
        this.version = version
        this.renderEntryPoint = renderEntryPoint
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
