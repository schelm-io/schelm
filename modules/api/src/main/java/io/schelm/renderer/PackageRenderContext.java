// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Exact compiled-member and authoritative text inputs selected by a completed Package. */
public record PackageRenderContext(Path rendererArtifact, Map<String, Path> targetOwners, Path packageScripts,
        List<String> scriptEntries, List<String> scriptHelpers, String packageSource,
        Path inputDirectory, String defaultNamespace, ClassLoader classLoader, PreparedAppOp appOp) {
    public PackageRenderContext {
        targetOwners = Map.copyOf(targetOwners);
        scriptEntries = List.copyOf(scriptEntries);
        scriptHelpers = List.copyOf(scriptHelpers);
    }
    public PackageRenderContext forInvocation(ClassLoader loader, PreparedAppOp prepared) {
        return new PackageRenderContext(rendererArtifact, targetOwners, packageScripts, scriptEntries, scriptHelpers,
                packageSource, inputDirectory, defaultNamespace, Objects.requireNonNull(loader), prepared);
    }

    /** Access the prepared view through its renderer-facing contract. */
    public <T> T requireAppOp(Class<T> contract) {
        if (appOp == null) throw new IllegalStateException("Package has no prepared AppOp");
        return contract.cast(appOp.view());
    }
}
