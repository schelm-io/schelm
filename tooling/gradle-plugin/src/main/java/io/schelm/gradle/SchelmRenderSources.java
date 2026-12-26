// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.gradle.api.*;
import org.gradle.api.file.DuplicatesStrategy;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.tasks.*;
import org.gradle.api.tasks.compile.GroovyCompile;
import org.gradle.jvm.toolchain.*;
import org.gradle.plugins.ide.idea.model.IdeaModel;
import java.io.File;
import java.util.*;

/** Shared source/task seam, not a new runtime Package role. */
final class SchelmRenderSources {
    static TaskProvider<ValidateRenderScripts> configure(Project project) {
        project.getPluginManager().apply("groovy");
        var imported = project.getTasks().register("importSupplierRender", Sync.class, task -> {
            task.into(project.getLayout().getBuildDirectory().dir("schelm/imported-render"));
            task.setDuplicatesStrategy(DuplicatesStrategy.FAIL);
        });
        var extension = project.getExtensions().create("schelmRender", SchelmRenderExtension.class, project, imported);
        extension.getSourceDirectory().convention(project.getLayout().getProjectDirectory().dir("src/main/render"));
        extension.getEntries().convention(List.of()); extension.getHelpers().convention(List.of());
        extension.getSupplierResourcePath().convention("META-INF/schelm/supplier");
        extension.getIdeGdsl().convention(false);
        var java = project.getExtensions().getByType(JavaPluginExtension.class);
        var main = java.getSourceSets().getByName("main");
        var gdslDirectory = project.getLayout().getBuildDirectory().dir("idea/schelm-render-gdsl");
        project.afterEvaluate(ignored -> {
            if (!extension.getIdeGdsl().get()) return;
            project.getPluginManager().apply("idea");
            var module = project.getExtensions().getByType(IdeaModel.class).getModule();
            module.getResourceDirs().add(gdslDirectory.get().getAsFile());
            module.getGeneratedSourceDirs().add(gdslDirectory.get().getAsFile());
            var generate = project.getTasks().register("generateRenderGdsl", GenerateRenderGdsl.class, task -> {
                task.setGroup("schelm");
                task.setDescription("Refreshes local IntelliJ metadata for the selected RenderScripts.");
                task.getEntries().set(extension.getEntries());
                task.getSourceDirectory().set(extension.getSourceDirectory());
                task.getImportedDirectory().set(project.getLayout().dir(imported.map(Sync::getDestinationDir)));
                task.getSourceFiles().from(task.getSourceDirectory(), task.getImportedDirectory());
                task.getOutputDirectory().set(gdslDirectory);
                task.dependsOn(imported);
            });
            var prepare = project.getTasks().register("prepareSchelmIde", task -> {
                task.setGroup("schelm");
                task.setDescription("Builds local Schema classes and refreshes the RenderScript editor inputs.");
                task.dependsOn(main.getClassesTaskName(), generate);
            });
            var root = project.getRootProject();
            root.getPluginManager().withPlugin("com.blackbuild.takt.ide",
                plugin -> root.getTasks().named("prepareIde").configure(task -> task.dependsOn(prepare)));
        });
        var prepared = project.getTasks().register("prepareRenderSources", Sync.class, task -> {
            task.from(extension.getSourceDirectory()); task.from(imported);
            task.into(project.getLayout().getBuildDirectory().dir("schelm/render"));
            task.setDuplicatesStrategy(DuplicatesStrategy.FAIL);
        });
        var render = java.getSourceSets().create("render");
        var groovy = render.getExtensions().getByType(GroovySourceDirectorySet.class);
        groovy.setSrcDirs(List.of(extension.getSourceDirectory(), imported));
        // IDE source model only: joint compilation would change independent entry namespaces.
        project.getTasks().named(render.getCompileTaskName("groovy"), GroovyCompile.class).configure(task -> task.setEnabled(false));
        var compiler = project.getConfigurations().create("renderCompiler", config -> config.setCanBeConsumed(false));
        project.getDependencies().add(compiler.getName(), "org.apache.groovy:groovy:5.1.3");
        project.getDependencies().add(compiler.getName(), "io.schelm:schelm-runtime:" + SchelmPackagePlugin.toolingVersion());
        render.setCompileClasspath(project.files(main.getOutput(), main.getCompileClasspath(), main.getRuntimeClasspath(), compiler));
        var launcher = project.getExtensions().getByType(JavaToolchainService.class)
            .launcherFor(spec -> spec.getLanguageVersion().set(JavaLanguageVersion.of(21)));
        var validate = project.getTasks().register("validateRenderScripts", ValidateRenderScripts.class, task -> {
            task.setGroup("verification"); task.setDescription("Compiles each render entry with its helpers without executing entry bodies.");
            task.getSourceDirectory().set(project.getLayout().dir(prepared.map(Sync::getDestinationDir)));
            task.getEntries().set(extension.getEntries()); task.getHelpers().set(extension.getHelpers());
            task.getCompilerClasspath().from(compiler, project.provider(() ->
                task.getEntries().get().isEmpty() && task.getHelpers().get().isEmpty()
                    ? List.of() : render.getCompileClasspath()), pluginLocation());
            task.getLauncher().set(launcher);
            task.getDestinationDirectory().set(project.getLayout().getBuildDirectory().dir("schelm/validation-classes"));
            task.onlyIf("render sources are present or declared", ignored -> !task.getEntries().get().isEmpty()
                || !task.getHelpers().get().isEmpty() || (task.getSourceDirectory().isPresent() && task.getSourceDirectory().get().getAsFile().isDirectory()));
        });
        project.getTasks().named("check").configure(task -> task.dependsOn(validate));
        project.getTasks().named("jar").configure(task -> task.dependsOn(validate));
        return validate;
    }

    private static File pluginLocation() {
        try { return new File(SchelmRenderSources.class.getProtectionDomain().getCodeSource().getLocation().toURI()); }
        catch (java.net.URISyntaxException failure) { throw new GradleException("Cannot locate render validator", failure); }
    }
}
