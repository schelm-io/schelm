// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.api.ModelFileLoader;
import io.schelm.distribution.PackageResolver;
import io.schelm.distribution.PreparedProduct;
import io.schelm.distribution.RepositoryAuthentication;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** One deployment and its authoritative Operations plan, both relative to one checkout. */
record CheckoutDeployment(Path checkout, Path descriptor, GitOpsDescriptor deployment, Path projectFile,
                          OperationsProject project, PackageSelection operator, Map<?, ?> projectInput) {
    static CheckoutDeployment read(File directory, String name) {
        var checkout = directory.toPath().toAbsolutePath().normalize();
        if (name != null && !validName(name))
            throw new IllegalArgumentException("Invalid deployment name");
        var descriptor = (name == null ? checkout : checkout.resolve("deployments").resolve(name)).resolve("schelm.yaml");
        Map<?, ?> input = null;
        try {
            anchored(checkout, descriptor);
            if (!descriptor.getParent().toRealPath().equals(checkout.toRealPath().resolve(checkout.relativize(descriptor.getParent()))))
                throw new IllegalArgumentException("Deployment directory must use its own checkout path");
            if (Files.isSymbolicLink(descriptor))
                throw new IllegalArgumentException("Deployment descriptor must be an ordinary file");
            input = ModelFileLoader.readYaml(descriptor.toFile());
            var deployment = GitOpsDescriptor.Create.FromStruct(input, descriptor.toString());
            var projectFile = deployment.getOperationsProject() == null ? null : local(checkout, deployment.getOperationsProject());
            var projectInput = projectFile == null ? (Map<?, ?>) input.get("operations")
                    : ModelFileLoader.readYaml(projectFile.toFile());
            var project = projectFile == null ? deployment.getOperations()
                    : OperationsProject.Create.FromStruct(projectInput, projectFile.toString());
            var profile = project.getOperatorProfiles().get(deployment.getOperatorProfile());
            if (profile == null) throw new IllegalArgumentException("Selected Operator profile is absent from the Operations project");
            return new CheckoutDeployment(checkout, descriptor, deployment, projectFile, project, profile.getSelection(), projectInput);
        } catch (Exception | LinkageError | AssertionError failure) {
            throw new OperationFailure(OperationFailure.Stage.DESCRIPTOR,
                    DescriptorDiagnostics.describe(descriptor.toFile(), input, failure));
        }
    }

    private static OperationsProject readProject(GitOpsDescriptor deployment, Path projectFile) {
        return projectFile == null ? deployment.getOperations() : OperationsProject.Create.FromStruct(
                ModelFileLoader.readYaml(projectFile.toFile()), projectFile.toString());
    }

    Path lock() { return descriptor.resolveSibling("schelm.lock"); }
    Path schemaDirectory() { return descriptor.resolveSibling("schemas"); }
    Path operationsSchemaDirectory() { return descriptor.resolveSibling("ops-schemas"); }
    boolean explicitRoutes() { return projectInput.containsKey("routes"); }

    PackageResolver.Resolved resolve(RepositoryAuthentication authentication) throws IOException {
        return PackageResolver.resolve(checkout, lock(), deployment.getRepository(), selection(deployment.getApplicationPackage()),
                project.getRepository(), selection(operator), deployment.getOperatorProfile(), authentication);
    }

    PackageResolver.Resolved cached() throws IOException {
        return PackageResolver.cached(checkout, lock(), deployment.getRepository(), selection(deployment.getApplicationPackage()),
                project.getRepository(), selection(operator), deployment.getOperatorProfile());
    }

    PreparedProduct cachedOperator() throws IOException {
        var application = deployment.getApplicationPackage();
        return PackageResolver.cachedOperator(checkout, lock(),
                new PackageResolver.Selection(application.getId(), application.getVersion(), application.getLocation()),
                project.getRepository(), selection(operator), deployment.getOperatorProfile());
    }

    Path environment(String stage) throws IOException {
        if (!validName(stage)) throw new IllegalArgumentException("Invalid stage name");
        if (project.getStages().isEmpty()) return local("environments/" + stage + ".yaml");
        var selected = project.getStages().get(stage);
        if (selected == null) throw new IllegalArgumentException("Stage is absent from the Operations plan: " + stage);
        return local(selected.getEnvironment());
    }

    boolean isConventionalEnvironment(Path resolvedFile) throws IOException {
        if (!project.getStages().isEmpty()) return false;
        String filename = resolvedFile.getFileName().toString();
        if (!filename.endsWith(".yaml")) return false;
        String stage = filename.substring(0, filename.length() - ".yaml".length());
        return validName(stage) && RenderOutputPolicy.samePortablePath(
                resolvedFile, RenderOutputPolicy.resolvedPath(environment(stage)));
    }

    Path local(String value) throws IOException { return local(checkout, value); }

    private static Path local(Path checkout, String value) throws IOException {
        Path relative = Path.of(value);
        if (relative.isAbsolute() || value.isBlank() || value.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*"))
            throw new IllegalArgumentException("Expected checkout-relative local path");
        for (Path component : relative) if (component.toString().equals(".."))
            throw new IllegalArgumentException("Checkout input paths must not traverse parents");
        Path result = checkout.resolve(relative).normalize();
        anchored(checkout, result);
        return result;
    }

    private static void anchored(Path checkout, Path path) throws IOException {
        if (!RenderOutputPolicy.resolvedPath(path).startsWith(checkout.toRealPath()))
            throw new IllegalArgumentException("Checkout path follows an alias outside the checkout: " + path);
    }

    private PackageResolver.Selection selection(PackageSelection product) throws IOException {
        String location = product.getLocation();
        if (!location.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*")) local(location);
        return new PackageResolver.Selection(product.getId(), product.getVersion(), location);
    }

    private static boolean validName(String name) {
        return name != null && name.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,127}");
    }

    static File requireInput(Path path) throws IOException {
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) throw new NoSuchFileException(path.toString());
        return path.toFile();
    }

    List<Path> protectedInputs() throws IOException {
        return protectedInputs(null);
    }

    List<Path> protectedInputs(Path template) throws IOException {
        var paths = new ArrayList<>(List.of(descriptor, lock(), local(deployment.getModels().getApplication())));
        addProjectInputs(paths, projectFile, project, template);
        for (var value : deployment.getModels().getInputs().values()) paths.add(local(value));
        for (var value : deployment.getModels().getFactAssignments().values()) paths.add(local(value));
        if (deployment.getRender() != null && deployment.getRender().getInputs() != null)
            paths.add(local(deployment.getRender().getInputs()));
        addPackageSource(paths, deployment.getApplicationPackage(), deployment.getRepository());
        return paths;
    }

    private void addProjectInputs(List<Path> paths, Path projectPath, OperationsProject plan, Path template) throws IOException {
        if (projectPath != null) paths.add(projectPath);
        if (plan.getStages().isEmpty()) {
            var environments = local("environments");
            if (template == null || !template.startsWith(environments)) paths.add(environments);
        }
        for (var fragment : plan.getShared()) addModelPath(paths, fragment.getPath(), template);
        for (var stage : plan.getStages().values()) {
            addModelPath(paths, stage.getEnvironment(), template);
            if (stage.getOverlay() != null) addModelPath(paths, stage.getOverlay(), template);
            for (var fragment : stage.getFragments()) addModelPath(paths, fragment.getPath(), template);
        }
        for (var profile : plan.getOperatorProfiles().values())
            addPackageSource(paths, profile.getSelection(), plan.getRepository());
    }

    private void addModelPath(List<Path> paths, String name, Path template) throws IOException {
        Path path = local(name);
        if (!path.equals(template)) paths.add(path);
    }

    private void addPackageSource(List<Path> paths, PackageSelection selection, String repository) throws IOException {
        String location = selection.getLocation();
        if (!location.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*")) paths.add(local(location));
        else if (location.startsWith("file:")) paths.add(Path.of(URI.create(location)));
        else if (location.startsWith("maven:") && repository != null && repository.startsWith("file:"))
            paths.add(Path.of(URI.create(repository)));
    }

    void addPublicationFootprints(List<Path> paths) throws IOException {
        addPublicationFootprints(paths, descriptor, deployment.getRender());
    }

    private void addPublicationFootprints(List<Path> paths, Path owner, RenderSelection render) throws IOException {
        paths.addAll(RenderOutputPolicy.publicationFootprint(owner.resolveSibling("schemas")));
        paths.addAll(RenderOutputPolicy.publicationFootprint(owner.resolveSibling("ops-schemas")));
        if (render != null && render.getOutput() != null)
            paths.addAll(RenderOutputPolicy.publicationFootprint(local(render.getOutput())));
    }

    List<Path> neighbors() throws IOException {
        return neighbors(null);
    }

    List<Path> neighbors(Path template) throws IOException {
        var paths = new ArrayList<Path>();
        var rootDescriptor = checkout.resolve("schelm.yaml");
        if (!descriptor.equals(rootDescriptor) && !Files.notExists(rootDescriptor, LinkOption.NOFOLLOW_LINKS)) {
            paths.add(rootDescriptor);
            paths.add(rootDescriptor.resolveSibling("schelm.lock"));
            addNeighborInputs(paths, rootDescriptor, template);
        }
        Path deployments = checkout.resolve("deployments");
        if (Files.isDirectory(deployments)) {
            try (var entries = Files.list(deployments)) {
                for (Path sibling : entries.sorted().toList()) {
                    if (sibling.equals(descriptor.getParent())) continue;
                    paths.add(sibling);
                    if (Files.isDirectory(sibling)) addNeighborInputs(paths, sibling.resolve("schelm.yaml"), template);
                }
            }
        }
        return paths;
    }

    void requireOwnedOutput(Path destination) throws IOException {
        Path deployments = checkout.resolve("deployments");
        boolean named = !descriptor.getParent().equals(checkout);
        if (!named && !Files.isDirectory(deployments)) return;
        Path selected = RenderOutputPolicy.resolvedPath(destination);
        if (named && selected.startsWith(descriptor.getParent().toRealPath())) return;
        var render = deployment.getRender();
        if (render != null && render.getOutput() != null
                && selected.equals(RenderOutputPolicy.resolvedPath(local(render.getOutput())))) return;
        throw new IllegalArgumentException("Publish inside the named deployment directory or select the declared render.output");
    }

    private void addNeighborInputs(List<Path> paths, Path sibling, Path template) {
        if (Files.notExists(sibling, LinkOption.NOFOLLOW_LINKS)) return;
        Path source = sibling;
        try {
            anchored(checkout, sibling);
            var input = GitOpsDescriptor.Create.FromStruct(ModelFileLoader.readYaml(requireInput(sibling)), sibling.toString());
            var projectPath = input.getOperationsProject() == null ? null : local(input.getOperationsProject());
            if (projectPath != null) source = projectPath;
            addProjectInputs(paths, projectPath, readProject(input, projectPath),
                    projectPath != null && projectPath.equals(projectFile) ? template : null);
            source = sibling;
            paths.add(local(input.getModels().getApplication()));
            for (var value : input.getModels().getInputs().values()) paths.add(local(value));
            for (var value : input.getModels().getFactAssignments().values()) paths.add(local(value));
            addPackageSource(paths, input.getApplicationPackage(), input.getRepository());
            addPublicationFootprints(paths, sibling, input.getRender());
            if (input.getRender() != null && input.getRender().getInputs() != null)
                paths.add(local(input.getRender().getInputs()));
        } catch (Exception | LinkageError | AssertionError failure) {
            throw new NeighborPublicationProblem(checkout.relativize(sibling), checkout.relativize(source), failure);
        }
    }

    static final class NeighborPublicationProblem extends IllegalArgumentException {
        final String descriptor;
        final String source;

        private NeighborPublicationProblem(Path descriptor, Path source, Throwable cause) {
            super("Cannot determine neighboring deployment protected paths", cause);
            this.descriptor = descriptor.toString().replace(File.separatorChar, '/');
            this.source = source.toString().replace(File.separatorChar, '/');
        }
    }
}
