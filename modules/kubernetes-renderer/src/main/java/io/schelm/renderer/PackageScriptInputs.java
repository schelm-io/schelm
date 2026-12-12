// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Select declared authoritative text in place. Never scans, copies, or reads renderer-JAR resources. */
public record PackageScriptInputs(Path directory, List<String> entries, List<String> helpers, String rootId) {
    public static PackageScriptInputs open(PackageRenderContext context) throws IOException {
        List<String> entries = context.scriptEntries(), helpers = context.scriptHelpers();
        if (entries.isEmpty() || entries.stream().anyMatch(p -> !p.endsWith(".render.groovy")))
            throw new IllegalArgumentException("Package must declare nonempty .render.groovy entries");
        if (helpers.stream().anyMatch(p -> !p.endsWith(".groovy") || p.endsWith(".render.groovy")))
            throw new IllegalArgumentException("Package helpers must be distinct .groovy sources");
        var selected = new ArrayList<>(entries); selected.addAll(helpers);
        if (new HashSet<>(selected).size() != selected.size())
            throw new IllegalArgumentException("Duplicate declared Script/helper input");
        Path requested = context.inputDirectory() == null ? context.packageScripts() : context.inputDirectory();
        if (requested == null) throw new IllegalArgumentException("Missing Package Script directory");
        Path root = requested.toRealPath();
        if (!Files.isDirectory(root)) throw new IllegalArgumentException("Script input root is not a directory: " + requested);
        // Slash and dot delimit disjoint groups, so neither group needs to backtrack.
        for (String name : selected) {
            if (!name.matches("[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)*+(?:\\.[A-Za-z0-9_-]+)++") || name.contains(".."))
                throw new IllegalArgumentException("Invalid declared Script/helper path: " + name);
            Path source = root.resolve(name).toRealPath();
            if (!source.startsWith(root) || !Files.isRegularFile(source))
                throw new IllegalArgumentException("Script/helper escapes input directory or is not a file: " + name);
        }
        String id = context.inputDirectory() == null ? "package:" + Objects.requireNonNull(context.packageSource(), "packageSource")
                : "checkout-override:" + root.toUri();
        return new PackageScriptInputs(root, entries, helpers, id);
    }
}
