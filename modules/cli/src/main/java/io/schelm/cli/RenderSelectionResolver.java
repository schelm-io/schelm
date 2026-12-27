// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.distribution.PreparedProduct;
import io.schelm.renderer.PackageRenderContext;
import java.nio.file.*;

/** Checkout-authored overrides supplement the outer Package's authoritative inputs. */
public final class RenderSelectionResolver {
    private RenderSelectionResolver() {}
    public static PackageRenderContext resolve(Path descriptor, PreparedProduct product, String inputs, String namespace) {
        Path directory = inputs == null ? null : descriptor.getParent().resolve(inputs).normalize();
        if (directory != null && (!Files.isDirectory(directory) || !Files.isReadable(directory)))
            throw new IllegalArgumentException(descriptor + ": render.inputs is not a directory: " + directory);
        return new PackageRenderContext(product.role("rendererJar"), product.targetOwners(), product.scriptDirectory(),
                product.scriptEntries(), product.scriptHelpers(), product.source(), directory, namespace, null, null);
    }
}
