// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.api.ModelFileLoader;
import io.schelm.api.StructuredInputProblem;
import io.schelm.distribution.ArtifactCoordinate;
import io.schelm.distribution.PackageResolver;
import io.schelm.distribution.PackageResolver.AdmissionAction;
import io.schelm.distribution.RepositoryAuthentication;
import io.schelm.runtime.ModelRenderFailure;
import io.schelm.runtime.OperationsSourceFailure;
import io.schelm.runtime.ScopedApplication;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;

/** Checked GitOps plan, independent of artifact acquisition and Model completion. */
record CheckoutSelection(CheckoutRepository repository, CheckoutRepository.Deployment registration,
                         GitOpsDescriptor deployment, CheckoutRepository.Operations context,
                         OperationsProject project, boolean explicitRoutes, RepositoryStage stage,
                         PackageResolver.Selection application, PackageResolver.Selection operator,
                         ApplicationOperationsPlan applicationOperations, List<CheckoutScopes.Scope> lineage) {
    static CheckoutSelection create(CheckoutRepository repository, CheckoutRepository.Deployment registration,
                                    GitOpsDescriptor deployment, CheckoutRepository.Operations context,
                                    CheckoutRepository.Authored<OperationsProject> project,
                                    RepositoryStage stage, PackageResolver.Selection application,
                                    PackageSelection operator) throws IOException {
        var selection = new CheckoutSelection(repository, registration, deployment, context, project.model(),
                project.input().containsKey("routes"), stage,
                application,
                selection(repository.paths, operator),
                ApplicationOperationsPlan.select(repository, registration, deployment, project.model(), stage.getName()),
                repository.scopes.lineage(registration == null ? null : registration.scope()));
        selection.checkSelectedPaths();
        return selection;
    }

    static PackageResolver.Selection selection(CheckoutPaths paths, PackageSelection product) throws IOException {
        return selection(paths, product.getId(), product.getVersion(), product.getLocation());
    }

    static PackageResolver.Selection selection(CheckoutPaths paths, String id, String version, String location) throws IOException {
        if (!uri(location)) paths.local(location);
        return new PackageResolver.Selection(id, version, location);
    }

    Path checkout() { return repository.paths.root(); }
    Path descriptor() { return registration == null ? null : registration.descriptor(); }
    Path projectFile() { return context.project(); }
    String stageName() { return stage.getName(); }
    LockMode lockMode() { return stage.effectiveLock(); }
    Path operatorLock() { return operatorLock(stageName(), context.id()); }
    Path applicationLock() {
        return registration == null ? null : applicationLock(stageName(), registration.id());
    }

    private Path applicationLock(String stage, String id) {
        return repository.lockDirectory.resolve(stage).resolve("deployments").resolve(id + ".lock");
    }

    private Path operatorLock(String stage, String id) {
        return repository.lockDirectory.resolve(stage).resolve("operations").resolve(id + ".lock");
    }

    Path ownedLock() { return registration == null ? operatorLock() : applicationLock(); }

    Path schemaDirectory() { return schemaDirectory(stageName(), registration.id()); }
    Path operationsSchemaDirectory() {
        return operationsSchemaDirectory(stageName(), registration == null ? "operations" : "deployments",
                registration == null ? context.id() : registration.id());
    }

    private Path schemaDirectory(String stage, String id) {
        return checkout().resolve("schemas").resolve(stage).resolve("deployments").resolve(id);
    }

    private Path operationsSchemaDirectory(String stage, String kind, String id) {
        return checkout().resolve("ops-schemas").resolve(stage).resolve(kind).resolve(id);
    }

    Path configuredOutput() throws IOException {
        return registration == null ? null : output(registration.id(), deployment, stageName());
    }

    private Path output(String id, GitOpsDescriptor descriptorModel, String stage) throws IOException {
        Path base = outputBase(id, descriptorModel);
        return base == null ? null : base.resolve(stage);
    }

    private Path outputBase(String id, GitOpsDescriptor descriptorModel) throws IOException {
        var render = descriptorModel.getRender();
        if (render == null || render.getOutput() == null) return null;
        Path base = local(render.getOutput());
        if (base.equals(checkout())) throw new CheckoutProblem("render.output must be a directory below the checkout for " + id);
        return base;
    }

    Path assignment() { return applicationOperations.assignment(); }

    List<Path> defaults() { return CheckoutScopes.defaults(lineage); }

    ScopedApplication readScopedApplication() {
        return readScopedApplication(null);
    }

    /** A lineage with no selected defaults or managed version uses the ordinary YAML or Groovy path. */
    ScopedApplication readScopedApplication(String managedVersion) {
        var layers = lineage.stream().filter(scope -> scope.defaults() != null).toList();
        if (layers.isEmpty() && managedVersion == null) return null;

        var admitted = new ArrayList<ScopedApplication.Yaml>();
        for (var scope : layers) admitted.add(readScopedYaml(scope.defaults().toString(), scope.defaultsDeclaration()));
        var service = readScopedYaml(deployment.getModels().getApplication(),
                checkout().relativize(descriptor()) + " / models.application");
        return new ScopedApplication(admitted, service, managedVersion);
    }

    private ScopedApplication.Yaml readScopedYaml(String path, String declaration) {
        var file = GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES, () -> {
            try {
                return CheckoutPaths.requireInput(local(path));
            } catch (IOException failure) {
                throw new CheckoutProblem(declaration + " cannot read " + path, failure);
            }
        });
        Path source = checkout().relativize(file.toPath());
        String selection = declaration + " selects " + source;
        if (!ModelFileLoader.isYaml(file))
            throw ModelRenderFailure.applicationModel(
                    new CheckoutProblem(selection + ": Scoped Application sources require .yaml or .yml"));

        try {
            return new ScopedApplication.Yaml(source, declaration, ModelFileLoader.readYaml(file.toPath(), source.toString()));
        } catch (IOException failure) {
            throw new OperationFailure(OperationFailure.Stage.MODEL_SOURCES,
                    new CheckoutProblem(declaration + " cannot read " + source, failure));
        } catch (StructuredInputProblem failure) {
            throw ModelRenderFailure.applicationModel(new CheckoutProblem(selection + ": " + failure.getMessage(), failure));
        } catch (RuntimeException | LinkageError | AssertionError failure) {
            throw ModelRenderFailure.applicationModel(new CheckoutProblem(selection + ": cannot decode YAML", failure));
        }
    }

    Path local(String value) throws IOException { return repository.paths.local(value); }

    Path operationsSource(String value) throws IOException {
        return operationsSource(context, value);
    }

    private Path operationsSource(CheckoutRepository.Operations owner, String value) throws IOException {
        Path path = local(value);
        Path scope = owner.sourceRoot();
        if (!path.startsWith(scope)
                || !RenderOutputPolicy.resolvedPath(path).startsWith(RenderOutputPolicy.resolvedPath(scope)))
            throw new CheckoutProblem("Operations source is outside the registered sourceRoot for " + owner.id() + ": " + path);
        return path;
    }

    List<Path> selectedPaths() throws IOException {
        var inputs = new ArrayList<>(List.of(repository.source, projectFile()));
        inputs.addAll(repository.releaseFiles());
        var config = project.getStages().get(stageName());
        inputs.add(operationsSource(config.getEnvironment()));
        if (config.getOverlay() != null) inputs.add(operationsSource(config.getOverlay()));
        for (var fragment : project.getShared()) inputs.add(operationsSource(fragment.getPath()));
        for (var fragment : config.getFragments()) inputs.add(operationsSource(fragment.getPath()));
        applicationOperations.fragments().forEach(fragment -> inputs.add(fragment.source().toPath()));
        if (deployment != null) {
            inputs.add(descriptor());
            inputs.add(local(deployment.getModels().getApplication()));
            for (var value : deployment.getModels().getInputs().values()) inputs.add(local(value));
            if (assignment() != null) inputs.add(assignment());
            var render = deployment.getRender();
            if (render != null && render.getInputs() != null) local(render.getInputs());
        }
        return inputs;
    }

    private void checkSelectedPaths() throws IOException {
        var inputs = selectedPaths();
        GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES, () -> {
            OperationsFilePlan.requireDistinct(inputs);
            OperationsFilePlan.requireDistinct(defaults().stream().map(checkout()::resolve).toList());
            checkRegisteredInputIdentities(inputs);
            return null;
        });
    }

    private void checkRegisteredInputIdentities(List<Path> selected) throws IOException {
        var granted = new ArrayList<Path>();
        applicationOperations.fragments().forEach(fragment -> granted.add(fragment.source().toPath()));
        if (assignment() != null && !registration.assignments().containsKey(stageName())) granted.add(assignment());
        granted.removeIf(file -> !Files.isRegularFile(file));
        var defaults = repository.scopes.registeredDefaults(checkout());
        if (granted.isEmpty() && defaults.isEmpty()) return;
        if (!defaults.isEmpty()) checkManagedDefaultsPaths(defaults);

        var registeredInputs = new LinkedHashSet<Path>();
        var defaultsOnly = new ArrayList<Path>();
        for (var registered : repository.operations.values()) {
            registeredInputs.add(registered.project());
            try {
                var model = registered.equals(context) ? project : repository.readProject(registered).model();
                for (String value : operationsInputs(model))
                    addKnownInput(registeredInputs, () -> operationsSource(registered, value));
                if (!defaults.isEmpty())
                    for (var profile : model.getOperatorProfiles().values())
                        addKnownPackage(defaultsOnly, profile.getSelection(), model.getRepository());
            } catch (IOException | CheckoutProblem | DescriptorProblem ignored) {
                // Unavailable configuration in another scope has no known sources to compare here.
            }
        }
        for (var registered : repository.deployments.values()) {
            registeredInputs.add(registered.descriptor());
            for (String value : registered.assignments().values()) addKnownInput(registeredInputs, () -> local(value));
            try {
                var model = registered.equals(registration) ? deployment
                        : repository.readDeployment(registered, repository.membership.get(registered.id())).model();
                addKnownInput(registeredInputs, () -> local(model.getModels().getApplication()));
                for (String value : model.getModels().getInputs().values()) addKnownInput(registeredInputs, () -> local(value));
                if (!registered.equals(registration)) addKnownGrantInputs(registeredInputs, registered, model);
                else if (!defaults.isEmpty()) addKnownGrantInputs(defaultsOnly, registered, model);
                if (!defaults.isEmpty()) {
                    if (model.getRender() != null && model.getRender().getInputs() != null)
                        addKnownInput(defaultsOnly, () -> local(model.getRender().getInputs()));
                    addKnownPackage(defaultsOnly, model.getApplicationPackage(), model.getRepository());
                    checkConfiguredRenderPaths(defaults, registered, model);
                }
            } catch (IOException | CheckoutProblem | DescriptorProblem ignored) {
                // Selection keeps descriptor errors in their owning scope.
            }
        }
        if (!defaults.isEmpty()) {
            for (var release : repository.releases.values()) {
                try {
                    defaultsOnly.addAll(CheckoutRelease.localSources(repository, release));
                } catch (IOException | IllegalArgumentException | DescriptorProblem ignored) {
                    // The owning selection or publication diagnoses unavailable neighboring metadata.
                }
            }
        }
        OperationsFilePlan.requireSeparateInputs(checkout(), granted, registeredInputs);
        registeredInputs.addAll(selected);
        registeredInputs.addAll(defaultsOnly);
        OperationsFilePlan.requireSeparateInputs(checkout(), defaults, registeredInputs);
    }

    private void checkManagedDefaultsPaths(List<Path> defaults) throws IOException {
        for (String stage : repository.policy.getStages().keySet()) {
            for (var registered : repository.deployments.values()) {
                checkDefaultsDirectory(defaults, schemaDirectory(stage, registered.id()));
                checkDefaultsDirectory(defaults, operationsSchemaDirectory(stage, "deployments", registered.id()));
                checkDefaultsPath(defaults, applicationLock(stage, registered.id()));
            }
            for (var registered : repository.operations.values()) {
                checkDefaultsDirectory(defaults, operationsSchemaDirectory(stage, "operations", registered.id()));
                checkDefaultsPath(defaults, operatorLock(stage, registered.id()));
            }
            for (var release : repository.releases.values())
                checkDefaultsPath(defaults, repository.releaseLock(stage, release.id()));
        }
    }

    private void checkConfiguredRenderPaths(List<Path> defaults, CheckoutRepository.Deployment registered,
                                            GitOpsDescriptor model) throws IOException {
        Path base;
        try {
            base = outputBase(registered.id(), model);
        } catch (IOException | IllegalArgumentException unavailable) {
            // Admit only determinable render paths here. Publication still checks the configured output.
            return;
        }
        if (base == null) return;
        for (String stage : repository.policy.getStages().keySet()) checkDefaultsDirectory(defaults, base.resolve(stage));
        checkDefaultsPath(defaults, base);
    }

    private void checkDefaultsDirectory(List<Path> defaults, Path destination) throws IOException {
        for (Path affected : RenderOutputPolicy.publicationFootprint(destination)) checkDefaultsPath(defaults, affected);
    }

    private void checkDefaultsPath(List<Path> defaults, Path affected) {
        Path conflicting;
        try {
            conflicting = RenderOutputPolicy.conflictingProtectedPath(affected, defaults);
        } catch (IOException unavailable) {
            // An unresolvable footprint still goes through the owning publication guard.
            return;
        }
        if (conflicting == null) return;
        var source = checkout().relativize(conflicting);
        throw new OperationFailure(OperationFailure.Stage.DESCRIPTOR, new CheckoutProblem(
                repository.scopes.defaultsDeclaration(source) + " selects " + source
                        + " within managed publication path " + checkout().relativize(affected)));
    }

    private void addKnownPackage(List<Path> inputs, PackageSelection selection, String repositoryUrl) {
        if (selection == null) return;
        try {
            String location = selection.getLocation();
            if (location.startsWith("maven:") && repositoryUrl != null && repositoryUrl.startsWith("file:")) {
                var coordinate = ArtifactCoordinate.parse(location.substring("maven:".length()));
                if (coordinate.version().equals(selection.getVersion()))
                    inputs.add(Path.of(URI.create(repositoryUrl)).resolve(coordinate.repositoryPath("zip")));
            } else {
                addPackageSource(inputs, selection, repositoryUrl);
            }
        } catch (IOException | IllegalArgumentException ignored) {
            // An unselected invalid source is diagnosed when its own target is selected.
        }
    }

    private void addKnownGrantInputs(Collection<Path> inputs, CheckoutRepository.Deployment registered, GitOpsDescriptor model) {
        for (var changes : model.getOperationsChanges().values()) {
            var scope = new ApplicationOperationsPolicy.Scope(registered.context(), registered.id(), changes.getStage());
            var grant = repository.grants.get(scope);
            if (grant == null) continue;
            for (var fragment : changes.getFragments()) {
                String handle = fragment.getKey();
                if (handle == null) continue;
                List<String> replaced = fragment.getReplaces();
                boolean permitted = replaced.isEmpty() ? grant.additions()
                        : replaced.equals(List.of(handle)) && grant.permitsReplacement(handle);
                if (permitted) addKnownInput(inputs, () -> ApplicationOperationsPlan.source(repository.paths,
                        grant.root(), fragment.getPath(), scope.member()));
            }
            if (grant.assignments() && changes.getAssignments() != null
                    && !registered.assignments().containsKey(changes.getStage()))
                addKnownInput(inputs, () -> ApplicationOperationsPlan.source(repository.paths,
                        grant.root(), changes.getAssignments(), scope.member()));
        }
    }

    private static void addKnownInput(Collection<Path> paths, InputPath location) {
        try {
            Path file = location.read();
            if (Files.isRegularFile(file)) paths.add(file);
        } catch (IOException | IllegalArgumentException ignored) {
            // An unselected invalid path is diagnosed when its own target is selected.
        }
    }

    @FunctionalInterface
    private interface InputPath {
        Path read() throws IOException;
    }

    PackageResolver.PackagePin operatorPin() {
        return new PackageResolver.PackagePin(operator, project.getRepository(), operatorLock(), context.id(), context.profile());
    }

    PackageResolver.PackagePin applicationPin() {
        if (registration != null && repository.membership.containsKey(registration.id()))
            throw new CheckoutProblem("Release member " + registration.id() + " has no independent Application pin");
        return registration == null ? null
                : new PackageResolver.PackagePin(application, deployment.getRepository(), applicationLock(), registration.id(), null);
    }

    PackageResolver.Admission admit(boolean paired, AdmissionAction action, RepositoryAuthentication authentication,
                                    PackageResolver.BeforeLockWrite beforeWrite) throws IOException {
        var ops = operatorPin();
        var app = paired ? applicationPin() : null;
        var selected = selectedPaths();
        var locks = new ArrayList<Path>();
        repository.paths.ownPath(ops.path());
        locks.add(ops.path());
        if (paired) {
            repository.paths.ownPath(app.path());
            locks.add(app.path());
        }
        selected.addAll(locks);
        OperationsFilePlan.requireDistinct(selected);
        OperationsFilePlan.requireSeparateInputs(checkout(), repository.scopes.registeredDefaults(checkout()), locks);
        return PackageResolver.admit(checkout(), stageName(), lockMode() == LockMode.REQUIRED
                        ? PackageResolver.LockPolicy.REQUIRED : PackageResolver.LockPolicy.OPTIONAL,
                app, ops, action, authentication, beforeWrite, operatorCheck());
    }

    PackageResolver.OperatorCheck operatorCheck() {
        return applicationOperations.fragments().isEmpty() ? null : operator -> GitOpsRenderer.stage(
                        OperationFailure.Stage.MODEL_SOURCES, () -> {
                            applicationOperations.verifyRoots(checkout(), operator);
                            return null;
                        });
    }

    PackageResolver.Admission cached() throws IOException {
        return admit(true, AdmissionAction.REPLAY, null, null);
    }

    PackageResolver.Admission cachedOperator() throws IOException {
        return admit(false, AdmissionAction.REPLAY, null, null);
    }

    /** Inputs and publication footprints from the explicit catalog, including other stages and scopes. */
    enum Publication { RENDER, RENDER_BASE, RELEASE_RENDER, SCHEMAS, OPERATIONS_SCHEMAS, TEMPLATE, LOCK, RELEASE_LOCK }

    List<Path> protectedPaths(Path destination, Publication publication) throws IOException {
        boolean releaseWrite = publication == Publication.RELEASE_LOCK;
        boolean releaseRender = publication == Publication.RELEASE_RENDER;
        boolean lockWrite = publication == Publication.LOCK || releaseWrite;
        Path template = publication == Publication.TEMPLATE ? destination : null;
        var paths = new ArrayList<>(List.of(repository.source, checkout().resolve(".git"), checkout().resolve(".schelm"),
                checkout().resolve(".idea"), checkout().resolve(".vscode")));
        paths.addAll(repository.releaseFiles());
        paths.addAll(repository.scopes.registeredDefaults(checkout()));
        if (!releaseRender && !repository.releases.isEmpty()) paths.add(repository.releasePublicationRoot());
        // The resolver is the only publisher allowed to write its selected lock.
        if (!lockWrite) paths.add(repository.lockDirectory);
        if (publication != Publication.SCHEMAS) paths.add(checkout().resolve("schemas"));
        if (publication != Publication.OPERATIONS_SCHEMAS) paths.add(checkout().resolve("ops-schemas"));
        for (var grant : repository.grants.entrySet()) {
            // A selected template can create a single file inside its grant.
            if (template == null || registration == null || !grant.getKey().deployment().equals(registration.id())
                    || !template.startsWith(grant.getValue().root()))
                paths.add(grant.getValue().root());
        }
        var authoringSources = new ArrayList<AuthoringSource>();
        boolean checkAuthoring = publication == Publication.SCHEMAS && !repository.membership.isEmpty();
        for (var registered : repository.deployments.values()) {
            Path descriptor = registered.descriptor();
            try {
                paths.add(descriptor);
                Path owner = descriptor.getParent();
                boolean contextWrite = (template != null || lockWrite) && registration == null
                        && registered.context().equals(context.id());
                if (releaseWrite || releaseRender ? !owner.equals(checkout())
                        : !contextWrite && !registered.equals(registration) && foreignDirectory(owner, destination))
                    paths.add(owner);
                var model = registered.equals(registration) ? deployment
                        : repository.readDeployment(registered, repository.membership.get(registered.id())).model();
                addDeploymentPaths(paths, registered, model, destination, publication);
                if (checkAuthoring) addAuthoringSources(authoringSources, registered, model.getModels());
            } catch (Exception | LinkageError | AssertionError failure) {
                if (registered.equals(registration)) throw failure;
                throw new NeighborPublicationProblem(checkout().relativize(descriptor), failure);
            }
        }
        requireSeparateAuthoringViews(authoringSources);
        for (var registered : repository.operations.values()) {
            Path projectPath = registered.project();
            try {
                paths.add(projectPath);
                var model = registered.equals(context) ? project : repository.readProject(registered).model();
                addOperationsPaths(paths, registered, model, destination, template, publication);
            } catch (Exception | LinkageError | AssertionError failure) {
                if (registered.equals(context)) throw failure;
                throw new NeighborPublicationProblem(checkout().relativize(projectPath), failure);
            }
        }
        for (var release : repository.releases.values()) {
            try {
                paths.addAll(CheckoutRelease.localSources(repository, release));
            } catch (Exception | LinkageError | AssertionError failure) {
                throw new NeighborPublicationProblem(checkout().relativize(release.selection()), failure);
            }
            for (String stage : repository.policy.getStages().keySet()) {
                Path pin = repository.releaseLock(stage, release.id());
                if (!lockWrite || !pin.equals(destination)) paths.add(pin);
            }
        }
        for (String name : repository.policy.getStages().keySet())
            for (var deployed : repository.deployments.values()) {
                Path pin = applicationLock(name, deployed.id());
                if (!lockWrite || !pin.equals(destination)) paths.add(pin);
            }
        return paths;
    }

    private record AuthoringSource(CheckoutRepository.Deployment deployment, String authored, Path physical,
                                   String role, boolean managed) {}

    private void addAuthoringSources(List<AuthoringSource> sources, CheckoutRepository.Deployment registered,
                                     ModelSources models) throws IOException {
        var release = repository.membership.get(registered.id());
        String path = models.getApplication();
        String role = release == null ? "independent Application" : "managed Application in release " + release.id();
        sources.add(new AuthoringSource(registered, path, RenderOutputPolicy.resolvedPath(local(path)), role, release != null));
        for (var input : models.getInputs().entrySet()) {
            path = input.getValue();
            sources.add(new AuthoringSource(registered, path, RenderOutputPolicy.resolvedPath(local(path)),
                    "declared Model input " + input.getKey(), false));
        }
    }

    private void requireSeparateAuthoringViews(List<AuthoringSource> sources) throws IOException {
        for (var selected : sources) {
            if (!selected.deployment().equals(registration)) continue;
            for (var other : sources) {
                if (other.deployment().equals(registration) || !(selected.managed() || other.managed())) continue;
                if (SchemaExportService.samePhysicalFile(selected.physical(), other.physical()))
                    throw new OperationsSourceFailure(Path.of(selected.authored()).toFile(), null,
                            "Conflicting authoring schemas for " + selected.deployment().id() + " (" + selected.role()
                            + ") and " + other.deployment().id() + " (" + other.role() + ")", Path.of(other.authored()).toFile());
            }
        }
    }

    private boolean foreignDirectory(Path neighbor, Path destination) {
        if (neighbor.equals(checkout())) return false;
        if (registration == null) return true;
        Path owner = descriptor().getParent();
        return !neighbor.equals(owner) && !(owner.startsWith(neighbor) && destination.startsWith(owner));
    }

    private void addDeploymentPaths(List<Path> paths, CheckoutRepository.Deployment registered,
                                    GitOpsDescriptor model, Path destination, Publication publication) throws IOException {
        var models = model.getModels();
        paths.add(local(models.getApplication()));
        for (var value : models.getInputs().values()) paths.add(local(value));
        for (var value : registered.assignments().values()) paths.add(local(value));
        if (publication == Publication.TEMPLATE && registered.equals(registration))
            protectMixedAssignments(paths, registered, model);
        addPackageSource(paths, model.getApplicationPackage(), model.getRepository());
        if (model.getRender() != null && model.getRender().getInputs() != null)
            paths.add(local(model.getRender().getInputs()));
        if (publication == Publication.RELEASE_RENDER) {
            Path base = outputBase(registered.id(), model);
            if (base != null) paths.add(base);
        }
        for (String name : repository.policy.getStages().keySet()) {
            addPublication(paths, schemaDirectory(name, registered.id()), destination, publication == Publication.SCHEMAS && registered.equals(registration));
            addPublication(paths, operationsSchemaDirectory(name, "deployments", registered.id()), destination, publication == Publication.OPERATIONS_SCHEMAS && registered.equals(registration));
            Path output = output(registered.id(), model, name);
            if (output != null && !(publication == Publication.RENDER_BASE && registered.equals(registration)))
                addPublication(paths, output, destination,
                        publication == Publication.RENDER && registered.equals(registration) && stageName().equals(name));
        }
    }

    private void protectMixedAssignments(List<Path> paths, CheckoutRepository.Deployment registered,
                                         GitOpsDescriptor model) {
        // All other publications already reserve the entire grant directory.
        for (var changes : model.getOperationsChanges().values()) {
            var scope = new ApplicationOperationsPolicy.Scope(registered.context(), registered.id(), changes.getStage());
            var grant = repository.grants.get(scope);
            if (grant == null || !grant.assignments() || changes.getAssignments() == null) continue;
            try {
                Path file = local(changes.getAssignments());
                if (file.startsWith(grant.root())) paths.add(file);
            } catch (IOException | IllegalArgumentException ignored) {
                // This other stage cannot admit the path.
            }
        }
    }

    private void addOperationsPaths(List<Path> paths, CheckoutRepository.Operations registered, OperationsProject model,
                                    Path destination, Path template, Publication publication) throws IOException {
        for (String value : operationsInputs(model)) addModelPath(paths, registered, value, template);
        for (var profile : model.getOperatorProfiles().values())
            addPackageSource(paths, profile.getSelection(), model.getRepository());
        for (String name : repository.policy.getStages().keySet()) {
            addPublication(paths, operationsSchemaDirectory(name, "operations", registered.id()), destination,
                    publication == Publication.OPERATIONS_SCHEMAS && registration == null && registered.equals(context));
            Path pin = operatorLock(name, registered.id());
            if (publication != Publication.LOCK || !pin.equals(destination)) paths.add(pin);
        }

    }

    private static List<String> operationsInputs(OperationsProject model) {
        var inputs = new ArrayList<String>();
        model.getShared().forEach(fragment -> inputs.add(fragment.getPath()));
        for (var config : model.getStages().values()) {
            inputs.add(config.getEnvironment());
            if (config.getOverlay() != null) inputs.add(config.getOverlay());
            config.getFragments().forEach(fragment -> inputs.add(fragment.getPath()));
        }
        return inputs;
    }

    private void addModelPath(List<Path> paths, CheckoutRepository.Operations owner, String value, Path template) throws IOException {
        Path path = operationsSource(owner, value);
        boolean samePlan = owner.project().equals(projectFile()) && owner.profile().equals(context.profile());
        if (!path.equals(template) || !samePlan) paths.add(path);
    }

    private void addPackageSource(List<Path> paths, PackageSelection selection, String repositoryUrl) throws IOException {
        if (selection == null) return;
        String location = selection.getLocation();
        if (!uri(location)) paths.add(local(location));
        else if (location.startsWith("file:")) paths.add(Path.of(URI.create(location)));
        else if (location.startsWith("maven:") && repositoryUrl != null && repositoryUrl.startsWith("file:"))
            paths.add(Path.of(URI.create(repositoryUrl)));
    }

    private static boolean uri(String location) {
        return location.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*");
    }

    private static void addPublication(List<Path> paths, Path output, Path destination, boolean owner) throws IOException {
        if (!owner || !output.equals(destination)) paths.addAll(RenderOutputPolicy.publicationFootprint(output));
    }

    void protectPublication(Path destination, List<Path> protectedPaths) throws IOException {
        protectPublication(repository.paths, destination, protectedPaths);
    }

    static void protectPublication(CheckoutPaths paths, Path destination, List<Path> protectedPaths) throws IOException {
        Path checkout = paths.root();
        RenderOutputPolicy.protectPaths(checkout, destination, protectedPaths);
        for (Path affected : RenderOutputPolicy.publicationFootprint(destination)) {
            if (affected.startsWith(checkout)) paths.ownPath(affected);
            else if (RenderOutputPolicy.resolvedPath(affected).startsWith(checkout))
                throw new CheckoutProblem("Output publication cannot enter the checkout through an alias: " + affected);
            CheckoutPaths.protectNestedCheckout(affected);
        }
    }

    void requireOwnedOutput(Path destination) throws IOException {
        var selected = destination.toAbsolutePath().normalize();
        if (selected.equals(configuredOutput())) {
            Path base = selected.getParent();
            repository.paths.ownPath(base);
            RenderOutputPolicy.protectPath(base, protectedPaths(base, Publication.RENDER_BASE));
            return;
        }
        Path owner = descriptor().getParent();
        if (owner.equals(checkout()) && repository.deployments.size() == 1) return;
        if (!owner.equals(checkout()) && selected.startsWith(owner)) {
            boolean shared = repository.deployments.values().stream().filter(other -> !other.equals(registration))
                    .map(other -> other.descriptor().getParent())
                    .anyMatch(neighbor -> neighbor.startsWith(owner) && selected.startsWith(neighbor));
            if (!shared) return;
        }
        throw new CheckoutProblem("Publish within the deployment directory or at its declared render.output for this stage");
    }

    static final class NeighborPublicationProblem extends IllegalArgumentException {
        final String source;

        NeighborPublicationProblem(Path source, Throwable cause) {
            super("Cannot determine neighboring target protected paths", cause);
            this.source = source.toString();
        }
    }
}
