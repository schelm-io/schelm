// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.api.ModelFileLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/** The repository-owned catalog and the common F6 selection for CLI and callable hosts. */
final class CheckoutRepository {
    record Deployment(String id, Path descriptor, String context, Map<String, String> assignments) {}
    record Operations(String id, Path project, String profile, Path sourceRoot) {}
    final CheckoutPaths paths;
    final Path source;
    final GitOpsRepository policy;
    final Path lockDirectory;
    final Map<String, Deployment> deployments;
    final Map<String, Operations> operations;

    private CheckoutRepository(CheckoutPaths paths) throws IOException {
        this.paths = paths;
        source = paths.root().resolve(CheckoutPaths.CONFIG);
        var config = read(source, (values, name) -> GitOpsRepository.Create.FromStruct(values, name));
        policy = config.model();
        lockDirectory = paths.local(policy.getLockDirectory());
        if (lockDirectory.equals(paths.root()))
            throw new CheckoutProblem("lockDirectory must name a directory below the checkout");
        paths.ownPath(lockDirectory);

        var deployed = new LinkedHashMap<String, Deployment>();
        var projects = new LinkedHashMap<String, Operations>();
        boolean explicit = config.input().containsKey("deployments");
        if (explicit != config.input().containsKey("operationsProjects"))
            throw new CheckoutProblem("Declare both deployments and operationsProjects, or omit both for the root convention");

        if (explicit) {
            if (!(config.input().get("deployments") instanceof Map<?, ?>)
                    || !(config.input().get("operationsProjects") instanceof Map<?, ?>))
                throw new CheckoutProblem("deployments and operationsProjects must be mappings");
            for (var entry : policy.getDeployments().values()) {
                Path descriptor = paths.local(entry.getDescriptor());
                paths.ownPath(descriptor);
                for (String stage : entry.getAssignments().keySet())
                    if (!policy.getStages().containsKey(stage))
                        throw new CheckoutProblem("Unknown assignment stage " + stage + " for deployment " + entry.getName());
                deployed.put(entry.getName(), new Deployment(entry.getName(), descriptor,
                        entry.getOperationsContext(), entry.getAssignments()));
            }
            for (var entry : policy.getOperationsProjects().values()) {
                Path project = paths.local(entry.getProject());
                paths.ownPath(project);
                var scope = entry.getSourceRoot() == null ? project.getParent() : paths.local(entry.getSourceRoot());
                if (Files.exists(scope) && !Files.isDirectory(scope))
                    throw new CheckoutProblem("sourceRoot must be a directory for " + entry.getName());
                projects.put(entry.getName(), new Operations(entry.getName(), project, entry.getProfile(), scope));
            }
        } else {
            var descriptor = paths.root().resolve("schelm.yaml");
            var id = readDeployment(descriptor).getDeploymentId();
            deployed.put(id, new Deployment(id, descriptor, "default", Map.of()));
            projects.put("default", new Operations("default", paths.root().resolve("ops.schelm.yaml"), "default", paths.root()));
        }

        for (var deployment : deployed.values()) {
            if (!projects.containsKey(deployment.context()))
                throw new CheckoutProblem("Unknown Operations context " + deployment.context() + " for deployment " + deployment.id());
        }
        if (policy.getDefaultDeployment() != null && !deployed.containsKey(policy.getDefaultDeployment()))
            throw new CheckoutProblem("defaultDeployment must name a registered deployment");

        var documents = new ArrayList<Path>();
        documents.add(source);
        deployed.values().forEach(entry -> documents.add(entry.descriptor()));
        documents.addAll(projects.values().stream().map(Operations::project).distinct().toList());
        OperationsFilePlan.requireDistinct(documents);
        deployments = Collections.unmodifiableMap(deployed);
        operations = Collections.unmodifiableMap(projects);
    }

    static CheckoutSelection select(GitOpsTarget request, boolean allowOperations) {
        return GitOpsRenderer.stage(OperationFailure.Stage.DESCRIPTOR, () -> {
            Path cwd = request.cwd();
            Path target = absolute(cwd, request.target());
            Path explicitRoot = absolute(cwd, request.checkout());
            int selectors = (target == null ? 0 : 1) + (request.deployment() == null ? 0 : 1)
                    + (request.operations() == null ? 0 : 1);
            if (selectors > 1)
                throw new CheckoutProblem("Select only one positional target, --deployment or --operations");
            var paths = CheckoutPaths.discover(target == null ? cwd : target, explicitRoot);
            var repository = new CheckoutRepository(paths);
            return repository.selectTarget(request, target == null ? null : paths.invocationPath(target), allowOperations);
        });
    }

    private CheckoutSelection selectTarget(GitOpsTarget request, Path target, boolean allowOperations) throws IOException {
        Deployment deployment = null;
        Operations context = null;
        if (request.deployment() != null) {
            deployment = deployments.get(request.deployment());
            if (deployment == null) throw new CheckoutProblem("Unknown deployment: " + request.deployment());
        } else if (request.operations() != null) {
            if (!allowOperations) throw requiresDeployment();
            context = operations.get(request.operations());
            if (context == null) throw new CheckoutProblem("Unknown Operations context: " + request.operations());
        } else if (target != null && !target.toRealPath().equals(paths.root())) {
            paths.ownPath(target);
            var matches = deployments.values().stream().filter(entry -> matches(target, entry.descriptor())).toList();
            var projects = operations.values().stream().filter(entry -> matches(target, entry.project())).toList();
            int eligible = matches.size() + (allowOperations ? projects.size() : 0);
            if (eligible > 1)
                throw new CheckoutProblem("Ambiguous target path; select a registered file, --deployment or --operations: " + target);
            if (eligible == 0) {
                if (!projects.isEmpty()) throw requiresDeployment();
                throw new CheckoutProblem("Path is not a registered target: " + target);
            }
            if (!matches.isEmpty()) deployment = matches.getFirst();
            else context = projects.getFirst();
        } else if (policy.getDefaultDeployment() != null) {
            deployment = deployments.get(policy.getDefaultDeployment());
        } else if (deployments.size() == 1) {
            deployment = deployments.values().iterator().next();
        } else if (!deployments.isEmpty()) {
            throw new CheckoutProblem("Ambiguous deployment; use --deployment or a registered target path: " + deployments.keySet());
        } else if (!allowOperations) {
            throw requiresDeployment();
        } else if (operations.isEmpty()) {
            throw new CheckoutProblem("No registered target; register a deployment or Operations context in " + CheckoutPaths.CONFIG);
        } else if (operations.size() == 1) {
            context = operations.values().iterator().next();
        } else {
            throw new CheckoutProblem("Ambiguous Operations context; use --operations or a registered target path: " + operations.keySet());
        }

        if (deployment != null) context = operations.get(deployment.context());
        var descriptor = deployment == null ? null : readDeployment(deployment.descriptor());
        if (descriptor != null && !deployment.id().equals(descriptor.getDeploymentId()))
            throw new CheckoutProblem("deploymentId must match registered deployment " + deployment.id() + ": " + deployment.descriptor());
        var project = readProject(context);
        var stage = selectStage(project.model(), request.stage());
        var profile = project.model().getOperatorProfiles().get(context.profile());
        if (profile == null) throw new CheckoutProblem("Operator profile " + context.profile() + " is absent from " + context.project());
        return CheckoutSelection.create(this, deployment, descriptor, context, project, stage, profile.getSelection());
    }

    private RepositoryStage selectStage(OperationsProject project, String requested) {
        var active = policy.getActiveStage();
        if (active != null && requested != null && !active.equals(requested))
            throw new CheckoutProblem("Requested stage " + requested + " conflicts with activeStage " + active);
        var selected = active == null ? requested : active;
        var eligible = policy.getStages().keySet().stream().filter(project.getStages()::containsKey).toList();
        if (selected == null && eligible.size() == 1) selected = eligible.getFirst();
        if (selected == null) {
            if (eligible.isEmpty()) throw new CheckoutProblem("No configured stage is supported by the Operations project");
            throw new CheckoutProblem("Select a stage with -e/--environment: " + eligible);
        }
        if (!eligible.contains(selected))
            throw new CheckoutProblem("Stage is not configured for the selected Operations context: " + selected);
        return policy.getStages().get(selected);
    }

    private static Path absolute(Path cwd, String value) {
        if (value == null) return null;
        if (value.isBlank()) throw new CheckoutProblem("An explicit checkout or target path must not be blank");
        return cwd.resolve(value).normalize();
    }

    private static boolean matches(Path target, Path registered) {
        return target.equals(registered) || target.equals(registered.getParent());
    }

    private static IllegalArgumentException requiresDeployment() {
        return new CheckoutProblem("This command needs a registered deployment; select --deployment or a deployment path");
    }

    GitOpsDescriptor readDeployment(Path descriptor) throws IOException {
        var model = read(descriptor, (values, name) -> GitOpsDescriptor.Create.FromStruct(values, name)).model();
        if (!GitOpsRepository.validName(model.getDeploymentId()))
            throw new CheckoutProblem("Invalid deploymentId: " + descriptor);
        return model;
    }

    Authored<OperationsProject> readProject(Operations context) throws IOException {
        return read(context.project(), (values, name) -> OperationsProject.Create.FromStruct(values, name));
    }

    record Authored<T>(T model, Map<?, ?> input) {}

    private <T> Authored<T> read(Path file, BiFunction<Map<?, ?>, String, T> factory) throws IOException {
        paths.ownPath(file);
        Map<?, ?> input = null;
        try {
            input = ModelFileLoader.readYaml(CheckoutPaths.requireInput(file));
            return new Authored<>(factory.apply(input, file.toString()), input);
        } catch (Exception | LinkageError | AssertionError failure) {
            if (file.equals(source) || operationsFile(file)) {
                if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
                    String document = file.equals(source) ? CheckoutPaths.CONFIG : "Registered Operations project";
                    throw new DescriptorProblem(document, List.of("file is missing or unreadable"), true,
                            new CheckoutProblem("Cannot read " + paths.root().relativize(file), failure));
                }
                throw new CheckoutProblem("Invalid configuration " + paths.root().relativize(file), failure);
            }
            throw DescriptorDiagnostics.describe(file.toFile(), paths.root().relativize(file).toString(), input, failure);
        }
    }

    private boolean operationsFile(Path file) {
        return operations != null && operations.values().stream().anyMatch(entry -> entry.project().equals(file));
    }
}
