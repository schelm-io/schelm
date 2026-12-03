// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;
import org.gradle.jvm.toolchain.JavaLauncher;
import org.gradle.process.ExecOperations;
import javax.inject.Inject;
import org.gradle.work.DisableCachingByDefault;

/** Fork published trusted tooling without linking application Groovy into Gradle's classloader. */
@DisableCachingByDefault(because = "Local producer tooling and final verification; no remote build-cache contract")
public abstract class PackageTool extends DefaultTask {
    @Classpath public abstract ConfigurableFileCollection getToolClasspath();
    @Nested public abstract Property<JavaLauncher> getLauncher();
    @Input public abstract Property<String> getMainClass();
    @Input public abstract ListProperty<String> getArguments();
    @Input public abstract ListProperty<String> getVmArguments();
    @Inject protected abstract ExecOperations getExecOperations();

    public PackageTool() { getVmArguments().convention(java.util.List.of()); }

    @TaskAction public void runTool() {
        getExecOperations().javaexec(spec -> {
            spec.setExecutable(getLauncher().get().getExecutablePath().getAsFile());
            spec.setClasspath(getToolClasspath());
            spec.getMainClass().set(getMainClass());
            spec.args(getArguments().get());
            spec.jvmArgs(getVmArguments().get());
        }).assertNormalExitValue();
    }
}
