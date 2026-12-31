// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.codehaus.groovy.runtime.InvokerHelper;
import org.gradle.api.*;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.tasks.testing.Test;
import java.util.Set;

/** Opt-in qualified author-test lane using ordinary Gradle test/fixture variants. */
public final class SchelmAuthorTestingPlugin implements Plugin<Project> {
    @Override public void apply(Project project) {
        project.getPluginManager().apply("java");
        var extension = project.getExtensions().create("schelmAuthorTesting", SchelmAuthorTestingExtension.class);
        extension.getDslSourceSets().convention(Set.of("test", "testFixtures"));
        extension.getTestSupport().convention(false);

        // Use the native explicit opt-out rather than another Groovy-to-Spock selector (#1110).
        project.getPluginManager().withPlugin("com.blackbuild.convention.groovy", ignored ->
            InvokerHelper.invokeMethod(project.getExtensions().getByName("groovyDependencies"), "skipSpock", new Object[0]));
        var spock = project.getConfigurations().create("schelmAuthorSpock");
        spock.setCanBeConsumed(false);
        var testImplementation = project.getConfigurations().getByName("testImplementation");
        spock.defaultDependencies(deps -> {
            if (!hasModule(testImplementation, "org.spockframework", "spock-core"))
                deps.add(project.getDependencies().create("org.spockframework:spock-core:2.4-groovy-5.0"));
        });
        testImplementation.extendsFrom(spock);
        var runtimeOnly = project.getConfigurations().getByName("testRuntimeOnly");
        var runtimeClasspath = project.getConfigurations().getByName("testRuntimeClasspath");
        runtimeOnly.withDependencies(deps ->
            addDefault(project, runtimeClasspath, deps, "org.junit.platform:junit-platform-launcher"));
        testImplementation.withDependencies(deps -> {
            if (extension.getTestSupport().get())
                addDefault(project, testImplementation, deps, "io.schelm:schelm-test-support:" + SchelmPackagePlugin.toolingVersion());
        });
        project.getTasks().named("test", Test.class).configure(Test::useJUnitPlatform);

        project.getExtensions().getByType(JavaPluginExtension.class).getSourceSets().configureEach(source -> {
            if (!Set.of("test", "testFixtures").contains(source.getName())) return;
            var compileOnly = project.getConfigurations().getByName(source.getCompileOnlyConfigurationName());
            var implementation = project.getConfigurations().getByName(source.getImplementationConfigurationName());
            compileOnly.withDependencies(deps -> {
                if (extension.getDslSourceSets().get().contains(source.getName()))
                    addDefault(project, compileOnly, deps, "com.blackbuild.klum.ast:klum-ast:4.3.0-rc.2");
            });
            implementation.withDependencies(deps -> {
                if (extension.getDslSourceSets().get().contains(source.getName())) {
                    addDefault(project, implementation, deps, "com.blackbuild.klum.ast:klum-ast-runtime:4.3.0-rc.2");
                    addDefault(project, implementation, deps, selectedGroovy(project));
                }
            });
        });
        for (String plugin : Set.of("io.schelm.supplier", "io.schelm.package"))
            project.getPluginManager().withPlugin(plugin, ignored -> {
                var arguments = project.getObjects().newInstance(RenderTestArguments.class);
                arguments.getSourceDirectory().set(project.getExtensions().getByType(SchelmRenderExtension.class).getSourceDirectory());
                project.getTasks().named("test", Test.class).configure(task -> task.getJvmArgumentProviders().add(arguments));
            });
    }

    private static String selectedGroovy(Project project) {
        Object nativeConvention = project.getExtensions().findByName("groovyDependencies");
        if (nativeConvention == null) return "org.apache.groovy:groovy:5.1.3";
        @SuppressWarnings("unchecked")
        var selected = (org.gradle.api.provider.Provider<String>) InvokerHelper.invokeMethod(
            nativeConvention, "getGroovyVersionDependency", new Object[0]);
        return selected.getOrElse("org.apache.groovy:groovy:5.1.3");
    }

    private static void addDefault(Project project, Configuration visible, org.gradle.api.artifacts.DependencySet deps, String notation) {
        String[] parts = notation.split(":");
        if (!hasModule(visible, parts[0], parts[1]))
            deps.add(project.getDependencies().create(notation));
    }

    /** Declaration inheritance only: never resolve files/versions or inspect another role's graph. */
    private static boolean hasModule(Configuration visible, String group, String name) {
        return visible.getAllDependencies().stream().anyMatch(d -> group.equals(d.getGroup()) && name.equals(d.getName()));
    }
}
