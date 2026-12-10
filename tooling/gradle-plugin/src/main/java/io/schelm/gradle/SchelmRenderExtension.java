// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.*;
import org.gradle.api.tasks.*;
import javax.inject.Inject;
import java.util.*;

/** Original author text plus explicitly selected text from an ordinary Supplier JAR. */
public abstract class SchelmRenderExtension {
    private final Project project;
    private final TaskProvider<Sync> imported;
    private int selections;
    @Inject public SchelmRenderExtension(Project project, TaskProvider<Sync> imported) {
        this.project = project; this.imported = imported;
    }
    public abstract DirectoryProperty getSourceDirectory();
    public abstract ListProperty<String> getEntries();
    public abstract ListProperty<String> getHelpers();
    public abstract Property<String> getSupplierResourcePath();
    public abstract Property<Boolean> getIdeGdsl();

    /** Select paths relative to the Supplier's published resource directory; preserve their hierarchy. */
    public void fromSupplier(Configuration jar, String... paths) {
        var archive = jar.getElements().map(files -> {
            if (files.size() != 1) throw new IllegalArgumentException("fromSupplier requires one nontransitive Supplier JAR");
            return files.iterator().next().getAsFile();
        });
        int selection = ++selections;
        var selected = project.getTasks().register("selectSupplierRender" + selection, SelectSupplierRender.class, task -> {
            task.getArchive().set(project.getLayout().file(archive));
            task.getPaths().set(Arrays.asList(paths));
            task.getResourcePrefix().set(getSupplierResourcePath());
            task.getDestinationDirectory().set(project.getLayout().getBuildDirectory().dir("schelm/supplier-render/" + selection));
        });
        imported.configure(task -> task.from(selected));
    }
}
