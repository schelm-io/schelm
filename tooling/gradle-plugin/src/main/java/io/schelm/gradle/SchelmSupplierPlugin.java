// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.gradle.api.*;
import org.gradle.api.tasks.Sync;
import org.gradle.api.file.DuplicatesStrategy;
import org.gradle.api.tasks.bundling.Jar;

/** Supplier is an ordinary reusable JAR; no Application/Operations descriptor or ZIP publication. */
public final class SchelmSupplierPlugin implements Plugin<Project> {
    @Override public void apply(Project project) {
        SchelmRenderSources.configure(project);
        var extension = project.getExtensions().getByType(SchelmRenderExtension.class);
        project.getTasks().named("jar", Jar.class).configure(task ->
            task.into(extension.getSupplierResourcePath(), spec -> {
                spec.setDuplicatesStrategy(DuplicatesStrategy.FAIL);
                spec.from(project.getTasks().named("prepareRenderSources", Sync.class));
            }));
    }
}
