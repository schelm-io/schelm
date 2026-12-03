// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/** Exact compiled-member and authoritative text inputs selected by a completed Package. */
public record PackageRenderContext(Path rendererArtifact, Path targetArtifact, Path packageScripts,
        List<String> scriptEntries, List<String> scriptHelpers, String packageSource,
        Path inputDirectory, String defaultNamespace, ClassLoader classLoader) {
    public PackageRenderContext {
        scriptEntries = List.copyOf(scriptEntries);
        scriptHelpers = List.copyOf(scriptHelpers);
    }
    public PackageRenderContext withClassLoader(ClassLoader loader) {
        return new PackageRenderContext(rendererArtifact, targetArtifact, packageScripts, scriptEntries, scriptHelpers,
                packageSource, inputDirectory, defaultNamespace, Objects.requireNonNull(loader));
    }
}
