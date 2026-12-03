// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileTree;
import org.gradle.api.tasks.*;
import org.gradle.process.CommandLineArgumentProvider;
import java.util.List;

/** Original author text is an execution input, never validation class output. */
public abstract class RenderTestArguments implements CommandLineArgumentProvider {
    @Internal
    public abstract DirectoryProperty getSourceDirectory();

    // A class-renderer/Schema-only project may have no render directory.
    @InputFiles @PathSensitive(PathSensitivity.RELATIVE)
    public FileTree getSources() { return getSourceDirectory().getAsFileTree(); }

    @Override public Iterable<String> asArguments() {
        return List.of("-Dschelm.renderSources=" + getSourceDirectory().get().getAsFile().getAbsolutePath());
    }
}
