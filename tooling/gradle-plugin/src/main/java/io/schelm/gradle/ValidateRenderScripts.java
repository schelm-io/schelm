// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.*;
import org.gradle.api.provider.*;
import org.gradle.api.tasks.*;
import org.gradle.jvm.toolchain.JavaLauncher;
import org.gradle.process.ExecOperations;
import org.gradle.work.DisableCachingByDefault;
import javax.inject.Inject;
import java.util.*;
import java.io.File;

@DisableCachingByDefault(because = "Local compile-only feedback; no remote build-cache contract")
public abstract class ValidateRenderScripts extends DefaultTask {
    @InputDirectory @PathSensitive(PathSensitivity.RELATIVE) public abstract DirectoryProperty getSourceDirectory();
    @Input public abstract ListProperty<String> getEntries();
    @Input public abstract ListProperty<String> getHelpers();
    @Classpath public abstract ConfigurableFileCollection getCompilerClasspath();
    @Nested public abstract Property<JavaLauncher> getLauncher();
    @OutputDirectory public abstract DirectoryProperty getDestinationDirectory();
    @Inject protected abstract ExecOperations getExecOperations();
    @Inject protected abstract FileSystemOperations getFileSystemOperations();

    @TaskAction public void validate() throws java.io.IOException {
        var declared = new HashSet<>(getEntries().get()); declared.addAll(getHelpers().get());
        var root = getSourceDirectory().get().getAsFile().toPath();
        try (var paths = java.nio.file.Files.walk(root)) {
            var undeclared = paths.filter(path -> path.toString().endsWith(".groovy"))
                .map(path -> root.relativize(path).toString().replace(File.separatorChar, '/'))
                .filter(path -> !declared.contains(path)).sorted().toList();
            if (!undeclared.isEmpty()) throw new org.gradle.api.GradleException("Undeclared render sources: " + undeclared + "; select entries and helpers explicitly");
        }
        getFileSystemOperations().delete(spec -> spec.delete(getDestinationDirectory()));
        List<String> args = new ArrayList<>(List.of(getSourceDirectory().get().getAsFile().getAbsolutePath(),
            getDestinationDirectory().get().getAsFile().getAbsolutePath(), Integer.toString(getEntries().get().size())));
        args.addAll(getEntries().get()); args.addAll(getHelpers().get());
        getExecOperations().javaexec(spec -> {
            spec.setExecutable(getLauncher().get().getExecutablePath().getAsFile());
            spec.setClasspath(getCompilerClasspath());
            spec.getMainClass().set(CompileRenderSources.class.getName());
            spec.args(args);
        }).assertNormalExitValue();
    }
}
