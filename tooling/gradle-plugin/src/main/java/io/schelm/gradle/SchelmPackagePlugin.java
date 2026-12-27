// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import groovy.json.JsonSlurper;
import org.gradle.api.*;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.attributes.*;
import org.gradle.api.file.RegularFile;
import org.gradle.language.base.plugins.LifecycleBasePlugin;
import org.gradle.api.file.DuplicatesStrategy;
import org.gradle.api.provider.Provider;
import org.gradle.api.publish.PublishingExtension;
import org.gradle.api.publish.maven.MavenPublication;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.Jar;
import org.gradle.api.tasks.bundling.Zip;
import org.gradle.api.tasks.diagnostics.DependencyReportTask;
import org.gradle.jvm.toolchain.*;
import org.gradle.language.jvm.tasks.ProcessResources;
import java.io.File;
import java.util.*;

public final class SchelmPackagePlugin implements Plugin<Project> {
    private static final Map<String, String> OWNERS = Map.of(
        "roots.application", "applicationOwner", "roots.environment", "environmentOwner",
        "roots.environments", "environmentsOwner", "roots.overrides", "overridesOwner",
        "renderer", "rendererOwner", "preparation", "preparationOwner");

    @Override public void apply(Project project) {
        project.getPluginManager().apply("base");
        project.getPluginManager().apply("maven-publish");
        project.getPluginManager().apply("jvm-toolchains");
        var extension = project.getExtensions().create("schelmPackage", SchelmPackageExtension.class);
        var validateRender = SchelmRenderSources.configure(project);
        var render = project.getExtensions().getByType(SchelmRenderExtension.class);
        var preparedRender = project.getLayout().dir(project.getTasks().named("prepareRenderSources", org.gradle.api.tasks.Sync.class)
            .map(org.gradle.api.tasks.Sync::getDestinationDir));
        var absentRender = project.getObjects().directoryProperty();
        extension.getRenderDirectory().convention(extension.getDescriptor().flatMap(declaration ->
            declaration.containsKey("scripts") ? preparedRender : absentRender));
        render.getEntries().set(extension.getDescriptor().map(value -> scriptPaths(value, "entries")));
        render.getEntries().disallowChanges();
        render.getHelpers().set(extension.getDescriptor().map(value -> scriptPaths(value, "helpers")));
        render.getHelpers().disallowChanges();
        String toolingVersion = toolingVersion();
        extension.getArtifactId().convention(project.getName() + "-package");
        extension.getDescriptor().convention(Map.of());
        extension.getOwnTargetLibrary().convention(false);
        var bundled = configuration(project, "bundled", true);
        var targetLibraries = project.getConfigurations().dependencyScope("targetLibraries").get();
        bundled.extendsFrom(targetLibraries);
        var runtime = configuration(project, "providedRuntime", true);
        var operator = configuration(project, "providedOperator", true);
        Map<String, Configuration> owners = new TreeMap<>();
        OWNERS.forEach((role, name) -> owners.put(role, configuration(project, name, false)));
        for (String module : List.of("schelm-runtime", "schelm-kubernetes-renderer", "schelm-target-yaml"))
            project.getDependencies().add(runtime.getName(), "io.schelm:" + module + ":" + toolingVersion);
        var tooling = project.getConfigurations().create("packageSbomTooling", c -> c.setCanBeConsumed(false));
        project.getDependencies().add(tooling.getName(), "io.schelm:schelm-package-sbom:" + toolingVersion);
        var java21 = project.getExtensions().getByType(JavaToolchainService.class)
            .launcherFor(spec -> spec.getLanguageVersion().set(JavaLanguageVersion.of(21)));
        Provider<List<File>> selected = project.provider(() -> GradlePackageGraph.selected(bundled, runtime, operator));
        var publishing = project.getExtensions().getByType(PublishingExtension.class);
        var publication = publishing.getPublications().create("completePackage", MavenPublication.class);
        var ownIdentity = project.getObjects().mapProperty(String.class, Object.class);
        var ownJar = project.getObjects().fileProperty();
        // Publication coordinates are ordinary Gradle values, independently chosen from Package version.
        project.afterEvaluate(p -> {
            extension.getGroupId().convention(p.getGroup().toString());
            publication.setGroupId(extension.getGroupId().get());
            publication.setArtifactId(extension.getArtifactId().get());
            if (extension.getPackageVersion().isPresent()) publication.setVersion(extension.getPackageVersion().get());
            for (var candidate : publishing.getPublications().withType(MavenPublication.class)) {
                if (candidate != publication && candidate.getGroupId().equals(publication.getGroupId()) &&
                    candidate.getArtifactId().equals(publication.getArtifactId()) && candidate.getVersion().equals(publication.getVersion()))
                    throw new GradleException("Complete Package and thin publication must use different Maven coordinates: " + candidate.getName());
            }
            if (p.getTasks().findByName("jar") instanceof Jar jar) {
                ownJar.set(jar.getArchiveFile());
                if (extension.getOwnTargetLibrary().get())
                    p.getDependencies().add(bundled.getName(), p.files(jar.getArchiveFile()));
                Map<String, Object> identity = new LinkedHashMap<>();
                identity.put("group", p.getGroup().toString()); identity.put("name", p.getName());
                identity.put("version", p.getVersion().toString());
                ownIdentity.set(identity);
            }
        });
        var thinDescriptor = project.getTasks().register("writeOperatorDescriptor", WriteOperatorDescriptor.class, task -> {
            task.setGroup("schelm");
            task.getOutputDirectory().set(project.getLayout().getBuildDirectory().dir("generated/schelm-operator-descriptor"));
            task.getFields().set(project.provider(() -> {
                var declaration = extension.getDescriptor().get();
                if (!"operator".equals(declaration.get("kind")) || !ownJar.isPresent()) return Map.of();
                var files = owners.get("roots.environment").getFiles();
                if (files.size() != 1 || !files.iterator().next().equals(ownJar.get().getAsFile())) return Map.of();
                var roots = (Map<?, ?>) declaration.get("roots");
                var environment = roots == null ? null : (Map<?, ?>) roots.get("environment");
                if (declaration.get("id") == null || environment == null || environment.get("type") == null)
                    throw new GradleException("Own Operator descriptor needs id and roots.environment.type");
                return Map.of("id", declaration.get("id").toString(), "version", publishedIdentity(publishing, publication,
                    ownJar.get().getAsFile(), ownIdentity.get()).get("version").toString(),
                    "environmentType", environment.get("type").toString());
            }));
        });
        project.getPluginManager().withPlugin("java", ignored ->
            project.getTasks().named("processResources", ProcessResources.class).configure(task ->
                task.from(thinDescriptor.flatMap(WriteOperatorDescriptor::getOutputDirectory), spec -> spec.setDuplicatesStrategy(DuplicatesStrategy.FAIL))));
        var dependencies = project.getDependencies();
        var evidence = project.provider(() -> GradlePackageGraph.evidence(List.of(runtime, operator, bundled), dependencies, selected.get(),
            GradlePackageGraph.identity(extension.getGroupId().get(), extension.getArtifactId().get(), extension.getPackageVersion().get(), null, "zip"),
            ownJar.isPresent() ? ownJar.get().getAsFile() : null, publishedIdentity(publishing, publication,
                ownJar.isPresent() ? ownJar.get().getAsFile() : null, ownIdentity.getOrElse(Map.of()))));
        var targetRoots = project.getTasks().register("scanTargetLibraries", ScanTargetLibraries.class, task -> {
            task.setGroup("schelm");
            task.dependsOn(project.provider(() -> bundlePrerequisites(project, bundled, task, extension.getOwnTargetLibrary().get())));
            task.getArtifacts().from(project.provider(() -> GradlePackageGraph.targetArtifacts(
                targetLibraries, bundled, selected.get(),
                extension.getOwnTargetLibrary().get() ? ownJar.get().getAsFile() : null)));
            task.getDeclarations().set(project.getLayout().getBuildDirectory().file("package-input/targets.json"));
        });
        var targets = targetRoots.flatMap(ScanTargetLibraries::getDeclarations);
        var inputs = project.getTasks().register("writePackageInputs", WritePackageInputs.class, task -> {
            task.getDescriptor().set(extension.getDescriptor());
            task.getPackageVersion().set(extension.getPackageVersion());
            task.getResolutionEvidence().set(evidence);
            task.getTargetDeclarations().set(targets);
            task.dependsOn(bundled, runtime, operator);
            task.getComponentFiles().from(bundled, runtime, operator);
            owners.forEach((role, config) -> {
                task.dependsOn(config); task.getComponentFiles().from(config);
                task.getOwnerPaths().put(role, project.provider(() -> config.getFiles().stream().map(File::getAbsolutePath).sorted().toList()));
            });
            task.getDescriptorInput().set(project.getLayout().getBuildDirectory().file("package-input/descriptor.json"));
            task.getEvidenceFile().set(project.getLayout().getBuildDirectory().file("reports/package-sbom-evidence.json"));
        });
        var descriptor = project.getLayout().getBuildDirectory().file("package-descriptor/package.yaml");
        var writeDescriptor = project.getTasks().register("writePackageDescriptor", PackageTool.class, task -> {
            tool(task, tooling, java21, "io.schelm.distribution.PackageDescriptorWriter");
            task.dependsOn(inputs);
            var input = inputs.flatMap(WritePackageInputs::getDescriptorInput);
            task.getArguments().set(input.zip(descriptor, (a, b) -> List.of(path(a), path(b))));
            task.getInputs().file(input); task.getOutputs().file(descriptor);
        });
        var bom = project.getLayout().getBuildDirectory().file("package-sbom/sbom.cdx.json");
        var repeatBom = project.getLayout().getBuildDirectory().file("package-sbom-repeat/sbom.cdx.json");
        var generate = sbom(project, "writePackageSbom", bom, false, tooling, java21, inputs, writeDescriptor, descriptor, extension, selected, evidence);
        var repeatGenerate = sbom(project, "repeatPackageSbom", repeatBom, true, tooling, java21, inputs, writeDescriptor, descriptor, extension, selected, evidence);
        // Main's compiled output replaces our own JAR to avoid jar -> validation -> jar.
        // IDEA's source-set importer traverses the Java compile classpath. Expose the
        // selected JARs as Gradle file locations so they remain visible through the provider.
        var projectDirectory = project.getLayout().getProjectDirectory();
        var renderLibraries = project.files(selected.map(files -> files.stream()
            .filter(file -> !ownJar.isPresent() || !file.equals(ownJar.get().getAsFile()))
            .map(file -> projectDirectory.file(file.getAbsolutePath())).toList()), runtime, operator);
        var renderSourceSet = project.getExtensions().getByType(org.gradle.api.plugins.JavaPluginExtension.class)
            .getSourceSets().getByName("render");
        renderSourceSet.setCompileClasspath(renderSourceSet.getCompileClasspath().plus(renderLibraries));
        project.getTasks().withType(GenerateRenderGdsl.class).configureEach(task -> {
            var declaration = extension.getDescriptor();
            task.getModelType().set(declaration.map(value -> descriptorString(value, "roots", "application", "type")));
            task.getEnvironmentType().set(declaration.map(value -> descriptorString(value, "roots", "environment", "type")));
            task.getOperatorId().set(declaration.map(value -> descriptorString(value, "provided", "operator", "id")));
            task.getOperatorVersion().set(declaration.map(value -> descriptorString(value, "provided", "operator", "version")));
            task.getTargetDeclarations().set(targets);
            task.getOperatorLibraries().from(operator);
        });
        validateRender.configure(task -> {
            task.getSourceDirectory().set(extension.getRenderDirectory());
            task.dependsOn(project.provider(() -> bundlePrerequisites(project, bundled, task, false)));
        });
        var product = archive(project, "packageZip", "distributions", extension, descriptor, bom, selected, writeDescriptor, generate, bundled);
        product.configure(task -> task.dependsOn(validateRender));
        var repeat = archive(project, "repeatPackageZip", "package-repeat", extension, descriptor, repeatBom, selected, writeDescriptor, repeatGenerate, bundled);
        repeat.configure(task -> task.dependsOn(validateRender));
        project.getTasks().register("packageDependencyReport", DependencyReportTask.class, task -> {
            Set<Configuration> configs = new LinkedHashSet<>(List.of(bundled, runtime, operator)); configs.addAll(owners.values());
            task.setConfigurations(configs);
            task.setOutputFile(project.getLayout().getBuildDirectory().file("reports/package-dependencies.txt").get().getAsFile());
        });
        var verify = project.getTasks().register("verifyPackageAssembly", PackageTool.class, task -> {
            tool(task, tooling, java21, "io.schelm.packaging.PackageAssemblyVerifier");
            task.dependsOn(product, repeat, inputs, runtime, operator);
            task.getInputs().files(product.flatMap(Zip::getArchiveFile), repeat.flatMap(Zip::getArchiveFile),
                inputs.flatMap(WritePackageInputs::getEvidenceFile), bundled, runtime, operator);
            task.getInputs().files(renderInputs(extension));
            task.getArguments().set(project.provider(() -> {
                List<String> args = new ArrayList<>(List.of(path(product.get().getArchiveFile().get()), path(repeat.get().getArchiveFile().get()),
                    path(inputs.get().getEvidenceFile().get()), "--provided"));
                add(args, runtime.getFiles()); add(args, operator.getFiles());
                args.add("--operator"); add(args, operator.getFiles()); args.add("--bundled"); add(args, selected.get());
                if (extension.getRenderDirectory().isPresent()) { args.add("--render"); args.add(extension.getRenderDirectory().get().getAsFile().getAbsolutePath()); }
                return args;
            }));
        });
        project.getTasks().named(LifecycleBasePlugin.ASSEMBLE_TASK_NAME).configure(task -> task.dependsOn(product));
        project.getTasks().named(LifecycleBasePlugin.CHECK_TASK_NAME).configure(task -> task.dependsOn(verify));
        publication.artifact(product, artifact -> artifact.builtBy(verify));
    }

    private static List<? extends Task> bundlePrerequisites(Project project, Configuration bundled, Task task, boolean ownJar) {
        return bundled.getBuildDependencies().getDependencies(task).stream()
            .filter(dependency -> ownJar || !dependency.getName().equals("jar") || !dependency.getProject().equals(project))
            .toList();
    }

    static String toolingVersion() {
        try (var input = SchelmPackagePlugin.class.getResourceAsStream("tooling-version.properties")) {
            var metadata = new Properties();
            if (input == null) throw new GradleException("Missing plugin tooling version metadata");
            metadata.load(input);
            String version = metadata.getProperty("version");
            if (version == null || version.isBlank()) throw new GradleException("Missing plugin tooling version");
            return version;
        } catch (java.io.IOException failure) { throw new GradleException("Cannot read plugin tooling version", failure); }
    }

    private static String descriptorString(Map<String, Object> descriptor, String... path) {
        Object value = descriptorValue(descriptor, path);
        return value instanceof String name && !name.isBlank() ? name : null;
    }

    private static Object descriptorValue(Map<String, Object> descriptor, String... path) {
        Object value = descriptor;
        for (String key : path) value = value instanceof Map<?, ?> fields ? fields.get(key) : null;
        return value;
    }

    private static List<String> descriptorList(Map<String, Object> descriptor, String... path) {
        if (!(descriptorValue(descriptor, path) instanceof List<?> values)) return List.of();
        return values.stream().map(Object::toString).toList();
    }

    private static List<String> scriptPaths(Map<String, Object> descriptor, String key) {
        return descriptorList(descriptor, "scripts", key);
    }

    private static Map<String, Object> publishedIdentity(PublishingExtension publishing, MavenPublication product, File ownJar,
                                                         Map<String, Object> fallback) {
        Set<Map<String, Object>> identities = new HashSet<>();
        for (var candidate : publishing.getPublications().withType(MavenPublication.class)) {
            if (candidate == product) continue;
            for (var artifact : candidate.getArtifacts()) if (artifact.getFile().equals(ownJar))
                identities.add(GradlePackageGraph.identity(candidate.getGroupId(), candidate.getArtifactId(), candidate.getVersion(),
                    artifact.getClassifier(), artifact.getExtension()));
        }
        if (identities.size() > 1) throw new GradleException("Own JAR has ambiguous publication artifact identities");
        return identities.isEmpty() ? fallback : identities.iterator().next();
    }

    private static Configuration configuration(Project project, String name, boolean transitive) {
        return project.getConfigurations().create(name, c -> {
            c.setCanBeConsumed(false); c.setTransitive(transitive);
            c.getAttributes().attribute(Usage.USAGE_ATTRIBUTE, project.getObjects().named(Usage.class, Usage.JAVA_RUNTIME));
            c.getAttributes().attribute(Category.CATEGORY_ATTRIBUTE, project.getObjects().named(Category.class, Category.LIBRARY));
            c.getAttributes().attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, project.getObjects().named(LibraryElements.class, LibraryElements.JAR));
        });
    }

    private static void tool(PackageTool task, Configuration tooling, Provider<JavaLauncher> java21, String main) {
        task.setGroup("schelm"); task.getToolClasspath().from(tooling); task.getLauncher().set(java21); task.getMainClass().set(main);
    }

    @SuppressWarnings("unchecked")
    private static TaskProvider<PackageTool> sbom(Project project, String name, Provider<RegularFile> output, boolean repeated,
        Configuration tooling, Provider<JavaLauncher> java21, TaskProvider<WritePackageInputs> inputs, TaskProvider<PackageTool> descriptorTask,
        Provider<RegularFile> descriptor, SchelmPackageExtension extension, Provider<List<File>> selected, Provider<String> evidence) {
        return project.getTasks().register(name, PackageTool.class, task -> {
            tool(task, tooling, java21, "io.schelm.packaging.ProductSbom");
            task.dependsOn(inputs, descriptorTask);
            task.getInputs().files(descriptor, inputs.flatMap(WritePackageInputs::getEvidenceFile), selected, renderInputs(extension));
            task.getInputs().files(evidence.map(json -> ((List<Map<String, Object>>) ((Map<?, ?>) new JsonSlurper().parseText(json)).get("artifacts"))
                .stream().map(a -> a.get("pom")).filter(Objects::nonNull).toList()));
            task.getOutputs().file(output);
            if (repeated) task.getVmArguments().set(List.of("-Duser.timezone=Pacific/Honolulu", "-Duser.language=tr", "-Duser.country=TR"));
            task.getArguments().set(project.provider(() -> {
                List<String> args = new ArrayList<>(List.of("generate", path(descriptor.get()), path(inputs.get().getEvidenceFile().get()), path(output.get())));
                if (extension.getRenderDirectory().isPresent()) args.add(extension.getRenderDirectory().get().getAsFile().getAbsolutePath());
                return args;
            }));
        });
    }

    private static TaskProvider<Zip> archive(Project project, String name, String directory, SchelmPackageExtension extension,
        Provider<RegularFile> descriptor, Provider<RegularFile> bom, Provider<List<File>> selected,
        TaskProvider<PackageTool> descriptorTask, TaskProvider<PackageTool> bomTask, Configuration bundled) {
        return project.getTasks().register(name, Zip.class, task -> {
            task.setGroup("schelm"); task.dependsOn(descriptorTask, bomTask, bundled);
            task.getArchiveBaseName().set(extension.getArtifactId()); task.getArchiveVersion().set(extension.getPackageVersion());
            task.getDestinationDirectory().set(project.getLayout().getBuildDirectory().dir(directory));
            task.setDuplicatesStrategy(DuplicatesStrategy.FAIL); task.setPreserveFileTimestamps(false); task.setReproducibleFileOrder(true);
            task.from(descriptor); task.into("metadata", spec -> spec.from(bom)); task.into("lib", spec -> spec.from(selected));
            task.into("render", spec -> spec.from(renderInputs(extension)));
            task.from(extension.getLicenseFile().map(file -> List.of(file.getAsFile())).orElse(List.of()),
                    spec -> spec.rename(ignored -> "LICENSE"));
        });
    }

    private static Provider<List<File>> renderInputs(SchelmPackageExtension extension) {
        return extension.getRenderDirectory().map(dir -> List.of(dir.getAsFile())).orElse(List.of());
    }

    private static String path(RegularFile file) { return file.getAsFile().getAbsolutePath(); }
    private static void add(List<String> args, Collection<File> files) { files.stream().map(File::getAbsolutePath).sorted().forEach(args::add); }
}
