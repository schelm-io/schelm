// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.*;
import org.gradle.api.provider.*;
import org.gradle.api.tasks.*;
import org.gradle.work.DisableCachingByDefault;
import javax.inject.Inject;
import java.io.IOException;
import java.util.*;
import java.util.zip.ZipFile;

/** Exact explicit JAR members, materialized by Gradle's ordinary sync operation. */
@DisableCachingByDefault(because = "Local source materialization; no remote build-cache contract")
public abstract class SelectSupplierRender extends DefaultTask {
    @InputFile @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getArchive();
    @Input public abstract Property<String> getResourcePrefix();
    @Input public abstract ListProperty<String> getPaths();
    @OutputDirectory public abstract DirectoryProperty getDestinationDirectory();
    @Inject protected abstract ArchiveOperations getArchiveOperations();
    @Inject protected abstract FileSystemOperations getFileSystemOperations();

    @TaskAction public void select() throws IOException {
        String prefix = getResourcePrefix().get();
        relativePath(prefix);
        Set<String> members = new LinkedHashSet<>();
        for (String path : getPaths().get()) {
            relativePath(path);
            if (!members.add(prefix + "/" + path))
                throw new GradleException("Duplicate selected Supplier destination: " + path);
        }
        Map<String, Long> counts = new HashMap<>();
        var archive = getArchive().get().getAsFile();
        try (ZipFile zip = new ZipFile(archive)) {
            zip.stream().filter(entry -> !entry.isDirectory() && members.contains(entry.getName()))
                .forEach(entry -> counts.merge(entry.getName(), 1L, Long::sum));
        }
        for (String member : members) {
            if (!counts.containsKey(member))
                throw new GradleException("Missing requested Supplier resource '" + member + "' in " + archive);
            if (counts.get(member) != 1)
                throw new GradleException("Ambiguous duplicate Supplier archive member '" + member + "' in " + archive);
        }
        getFileSystemOperations().sync(spec -> {
            spec.into(getDestinationDirectory());
            spec.setDuplicatesStrategy(DuplicatesStrategy.FAIL);
            spec.from(getArchiveOperations().zipTree(archive), source -> {
                // A predicate selects literal names; Gradle include glob patterns are deliberately not used.
                source.include(element -> element.isDirectory() || members.contains(element.getPath()));
                source.eachFile(file -> file.setPath(file.getPath().substring(prefix.length() + 1)));
                source.setIncludeEmptyDirs(false);
            });
        });
    }

    private static void relativePath(String path) {
        if (path.isEmpty() || path.startsWith("/") || path.contains("\\") || path.matches("^[A-Za-z]:.*") ||
            Arrays.stream(path.split("/", -1)).anyMatch(part -> part.isEmpty() || part.equals(".") || part.equals("..")))
            throw new GradleException("Supplier resource paths must be unambiguous relative '/' paths: '" + path + "'");
    }
}
