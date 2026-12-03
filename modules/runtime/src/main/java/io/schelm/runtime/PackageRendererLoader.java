// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import io.schelm.api.PackageMetadata;
import io.schelm.distribution.PreparedProduct;
import io.schelm.renderer.ApplicationPackageRenderer;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.*;

/** Load only the renderer implementation supplied by the explicitly selected local artifact. */
public final class PackageRendererLoader {
    private PackageRendererLoader() {}
    /** The outer descriptor selects one exact defining member for each concrete root. */
    public static void requireRootSource(Class<?> type, Path owner, String role) {
        try {
            var source = type.getProtectionDomain().getCodeSource();
            if (owner != null && source != null && Files.isSameFile(owner, Path.of(source.getLocation().toURI()))) return;
        } catch (IOException | URISyntaxException failure) {
            throw new IllegalArgumentException("Cannot verify Package root source: " + type.getName(), failure);
        }
        throw new IllegalArgumentException("Package root '" + type.getName()
                + "' must come from its explicitly declared " + role + " member: " + owner);
    }

    /** Caller context cannot replace the renderer owner declared by the outer product. */
    public static void requireRendererSelection(PreparedProduct product, Path selected) {
        Path declared = product.role("rendererJar");
        try {
            if (product.descriptor().scriptRenderer() && declared == null && selected == null) return;
            if (declared != null && selected != null && Files.isSameFile(declared, selected)) return;
        } catch (IOException failure) {
            throw new IllegalArgumentException("Cannot verify explicitly selected renderer artifact: " + selected, failure);
        }
        throw new IllegalArgumentException("Renderer implementation must come from explicitly selected artifact declared by Package: "
                + "declared " + declared + "; selected " + selected);
    }

    /** Validate the exact target role before any renderer construction or Model evaluation. */
    public static void requireTargetSelection(PreparedProduct product, Path selected) {
        Path declared = product.role("targetsJar");
        try {
            if (declared == null && selected == null) return;
            if (declared != null && selected != null && Files.isSameFile(declared, selected)) return;
        } catch (IOException failure) {
            throw new IllegalArgumentException("Cannot verify explicitly selected target artifact: " + selected, failure);
        }
        throw new IllegalArgumentException("Targets must come from explicitly selected artifact declared by Package: "
                + "declared " + declared + "; selected " + selected);
    }

    public static void requireTargetSources(PreparedProduct product, ClassLoader loader) {
        for (String name : product.descriptor().targetTypes()) {
            try {
                requireRootSource(Class.forName(name, false, loader), product.role("targetsJar"), "targetsJar");
            } catch (ClassNotFoundException | LinkageError failure) {
                throw new IllegalArgumentException("Cannot load declared target '" + name + "' from " + product.role("targetsJar"), failure);
            }
        }
    }

    public static ApplicationPackageRenderer loadScript(PreparedProduct product, ClassLoader loader) {
        try {
            Class<?> implementation = Class.forName("io.schelm.renderer.ScriptPackageRenderer", true,
                    PackageRendererLoader.class.getClassLoader());
            return (ApplicationPackageRenderer) implementation.getConstructor(
                    io.schelm.distribution.ProductDescriptor.class, Path.class, ClassLoader.class)
                    .newInstance(product.descriptor(), product.role("targetsJar"), loader);
        } catch (java.lang.reflect.InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof RuntimeException runtime) throw runtime;
            if (cause instanceof Error error) throw error;
            throw new IllegalArgumentException("Platform Script renderer rejected the declared target policy", cause);
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IllegalArgumentException("Cannot construct the platform Script renderer; install the matching kubernetes-renderer module", failure);
        }
    }

    public static ApplicationPackageRenderer load(PackageMetadata metadata, Path artifact, ClassLoader loader) {
        String entry = metadata.getRenderEntryPoint();
        if (entry == null || entry.isBlank())
            throw new IllegalArgumentException("Package '" + metadata.getId() + "' has no renderEntryPoint");
        try {
            Class<? extends ApplicationPackageRenderer> type = Class.forName(entry, false, loader)
                    .asSubclass(ApplicationPackageRenderer.class);
            var source = type.getProtectionDomain().getCodeSource();
            if (source == null) throw new IllegalArgumentException("Renderer implementation has no code source: " + entry);
            Path actual = Path.of(source.getLocation().toURI());
            if (!Files.isSameFile(actual, artifact))
                throw new IllegalArgumentException("Renderer implementation must come from explicitly selected artifact: "
                        + entry + "; selected " + artifact + "; actual " + actual);
            return type.getConstructor().newInstance();
        } catch (ReflectiveOperationException | IOException | URISyntaxException | ClassCastException | LinkageError failure) {
            throw new IllegalArgumentException("Package '" + metadata.getId() + "' cannot load renderer '" + entry
                    + "' from " + artifact, failure);
        }
    }
}
