// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.api.ModelFileLoader;
import io.schelm.distribution.PackageResolver.Admission;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/** The repository-owned catalog and the common F6 selection for CLI and callable hosts. */
final class CheckoutRepository {
    record Deployment(String id, Path descriptor, String context, Map<String, String> assignments, String scope) {}
    record Operations(String id, Path project, String profile, Path sourceRoot) {}
    record Release(String id, Path selection, Set<String> members) {}

    enum Command {
        RESOLVE, SCHEMAS, RENDER, INSPECT, INTRINSIC_OPERATIONS;

        boolean allowsOperations() { return this == RESOLVE || this == INTRINSIC_OPERATIONS; }
    }

    /** One command scope, with a release preflight for explicit resolve or paired member selection. */
    record Target(CheckoutSelection selected, CheckoutRelease release) {
        Admission replayMember() throws IOException {
            if (release == null) return selected.cached();
            return release.replay().members().get(selected.registration().id()).pair();
        }

        CheckoutSelection requireManagedAuthoring(String command) {
            if (release == null) return selected;
            GitOpsRenderer.stage(OperationFailure.Stage.LOCK, this::replayMember);
            throw new OperationFailure(OperationFailure.Stage.LOCK,
                    new CheckoutProblem(command + " for a release member requires managed Application authoring (#148)"));
        }
    }
    final CheckoutPaths paths;
    final Path source;
    final GitOpsRepository policy;
    final Path lockDirectory;
    final Map<String, Deployment> deployments;
    final Map<String, Operations> operations;
    final Map<String, Release> releases;
    final Map<String, Release> membership;
    final CheckoutScopes scopes;
    final Map<ApplicationOperationsPolicy.Scope, ApplicationOperationsPolicy.Grant> grants;
    private final Map<Path, String> writeSources = new LinkedHashMap<>();

    private CheckoutRepository(CheckoutPaths paths, String captureRelease) throws IOException {
        this.paths = paths;
        source = paths.root().resolve(CheckoutPaths.CONFIG);
        if (captureRelease != null) writeSources.put(source, null);
        var config = read(source, GitOpsRepository.class, (values, name) -> GitOpsRepository.Create.FromStruct(values, name));
        policy = config.model();
        scopes = CheckoutScopes.read(paths, config.input(), policy);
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
                        entry.getOperationsContext(), entry.getAssignments(), entry.getScope()));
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
            var id = readDeploymentDocument(descriptor, null).model().getDeploymentId();
            deployed.put(id, new Deployment(id, descriptor, "default", Map.of(), null));
            projects.put("default", new Operations("default", paths.root().resolve("ops.schelm.yaml"), "default", paths.root()));
        }

        for (var deployment : deployed.values()) {
            scopes.requireMembership(deployment.id(), deployment.scope());
            if (!projects.containsKey(deployment.context()))
                throw new CheckoutProblem("Unknown Operations context " + deployment.context() + " for deployment " + deployment.id());
        }
        if (policy.getDefaultDeployment() != null && !deployed.containsKey(policy.getDefaultDeployment()))
            throw new CheckoutProblem("defaultDeployment must name a registered deployment");

        var documents = new ArrayList<Path>();
        documents.add(source);
        deployed.values().forEach(entry -> documents.add(entry.descriptor()));
        documents.addAll(projects.values().stream().map(Operations::project).distinct().toList());
        deployments = Collections.unmodifiableMap(deployed);
        operations = Collections.unmodifiableMap(projects);
        if (config.input().containsKey("releases") && !(config.input().get("releases") instanceof Map<?, ?>))
            throw new CheckoutProblem("releases must be a mapping");
        if (!explicit && !policy.getReleases().isEmpty())
            throw new CheckoutProblem("Release members require an explicit deployments catalog");
        var groups = new LinkedHashMap<String, Release>();
        var members = new LinkedHashMap<String, Release>();
        for (var entry : policy.getReleases().values()) {
            var selection = releasePath(entry);
            var expected = new LinkedHashSet<String>();
            for (String member : entry.getMembers()) {
                if (!deployed.containsKey(member))
                    throw new CheckoutProblem("Release " + entry.getName() + " needs a registered deployment for member " + member);
                if (!expected.add(member))
                    throw new CheckoutProblem("Release " + entry.getName() + " repeats member " + member);
            }
            if (expected.isEmpty()) throw new CheckoutProblem("Release " + entry.getName() + " needs at least one member");
            var release = new Release(entry.getName(), selection, Collections.unmodifiableSet(expected));
            for (String member : expected) {
                var previous = members.putIfAbsent(member, release);
                if (previous != null)
                    throw new CheckoutProblem("Deployment " + member + " belongs to both " + previous.id() + " and " + release.id());
            }
            groups.put(release.id(), release);
            documents.add(selection);
            OperationsFilePlan.requireSeparateInputs(paths.root(), List.of(selection), scopes.registeredDefaults(paths.root()));
        }
        OperationsFilePlan.requireDistinct(documents);
        releases = Collections.unmodifiableMap(groups);
        membership = Collections.unmodifiableMap(members);
        var written = releases.get(captureRelease);
        if (written != null) {
            writeSources.put(written.selection(), null);
            for (String id : written.members()) {
                var member = deployments.get(id);
                writeSources.put(member.descriptor(), null);
                writeSources.put(operations.get(member.context()).project(), null);
            }
        }
        grants = ApplicationOperationsPolicy.read(this);
    }

    Map<Path, String> releaseWriteSources() { return Map.copyOf(writeSources); }

    private Path releasePath(RegisteredRelease release) throws IOException {
        Path selection = paths.local(release.getSelection());
        paths.ownPath(selection);
        var reserved = new ArrayList<>(List.of(lockDirectory));
        for (String name : List.of(".git", ".schelm", "schemas", "ops-schemas", ".idea", ".vscode")) {
            var directory = paths.root().resolve(name);
            reserved.add(directory);
            reserved.add(RenderOutputPolicy.resolvedPath(directory));
        }
        if (!ModelFileLoader.isYaml(selection.toFile())
                || reserved.stream().anyMatch(path -> RenderOutputPolicy.overlaps(path, selection)))
            throw new CheckoutProblem("Release " + release.getName() + " must select an owned YAML file outside managed paths: " + selection);
        return selection;
    }

    static Target select(GitOpsTarget request, Command command) {
        return select(request, command, false);
    }

    static Target select(GitOpsTarget request, Command command, boolean writeRelease) {
        return GitOpsRenderer.stage(OperationFailure.Stage.DESCRIPTOR, () -> {
            Path cwd = request.cwd();
            Path target = absolute(cwd, request.target());
            Path explicitRoot = absolute(cwd, request.checkout());
            int selectors = (target == null ? 0 : 1) + (request.deployment() == null ? 0 : 1)
                    + (request.operations() == null ? 0 : 1) + (request.release() == null ? 0 : 1);
            if (selectors > 1)
                throw new CheckoutProblem("Select only one positional target, --deployment, --operations or --release");
            var paths = CheckoutPaths.discover(target == null ? cwd : target, explicitRoot);
            var repository = new CheckoutRepository(paths, writeRelease ? request.release() : null);
            return repository.selectTarget(request, target == null ? null : paths.invocationPath(target), command);
        });
    }

    private Target selectTarget(GitOpsTarget request, Path target, Command command) throws IOException {
        boolean allowOperations = command.allowsOperations();
        Deployment deployment = null;
        Operations context = null;
        if (request.release() != null) {
            var release = releases.get(request.release());
            if (release == null) throw new CheckoutProblem("Unknown release: " + request.release());
            if (command == Command.RENDER) throw groupRender(release);
            if (command != Command.RESOLVE) {
                if (allowOperations) throw new CheckoutProblem("Select a member with --deployment or an Operations context with --operations");
                throw requiresDeployment();
            }
            return new Target(null, CheckoutRelease.select(this, release, request.stage()));
        } else if (request.deployment() != null) {
            deployment = deployments.get(request.deployment());
            if (deployment == null) throw new CheckoutProblem("Unknown deployment: " + request.deployment());
        } else if (request.operations() != null) {
            if (!allowOperations) throw requiresDeployment();
            context = operations.get(request.operations());
            if (context == null) throw new CheckoutProblem("Unknown Operations context: " + request.operations());
        } else if (target != null && !(Files.exists(target) && target.toRealPath().equals(paths.root()))) {
            paths.ownPath(target);
            var group = releases.values().stream().filter(entry -> entry.selection().equals(target)).findFirst();
            if (group.isPresent()) throw releaseSelector(group.get());
            var matches = deployments.values().stream().filter(entry -> matches(target, entry.descriptor())).toList();
            var projects = operations.values().stream().filter(entry -> matches(target, entry.project())).toList();
            var groups = releases.values().stream().filter(entry -> matches(target, entry.selection())).toList();
            int eligible = matches.size() + (allowOperations ? projects.size() : 0) + groups.size();
            if (eligible > 1)
                throw new CheckoutProblem("Ambiguous target path; select a registered file, --deployment, --operations or --release: " + target);
            if (!groups.isEmpty()) throw releaseSelector(groups.getFirst());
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

        var release = deployment == null ? null : membership.get(deployment.id());
        if (release != null && command != Command.INTRINSIC_OPERATIONS) {
            if (command == Command.RENDER) throw groupRender(release);
            if (command == Command.RESOLVE) throw releaseSelector(release);
            var group = CheckoutRelease.select(this, release, request.stage());
            return new Target(group.members().get(deployment.id()), group);
        }
        if (deployment != null) context = operations.get(deployment.context());
        var descriptor = deployment == null ? null : readDeployment(deployment, release).model();
        var project = readProject(context);
        var stage = selectStage(Map.of(context, project), request.stage());
        var operator = operatorSelection(context, project.model());
        var app = descriptor == null || release != null ? null
                : CheckoutSelection.selection(paths, descriptor.getApplicationPackage());
        return new Target(CheckoutSelection.create(this, deployment, descriptor, context, project, stage, app, operator), null);
    }

    PackageSelection operatorSelection(Operations context, OperationsProject project) {
        var profile = project.getOperatorProfiles().get(context.profile());
        if (profile == null) throw new CheckoutProblem("Operator profile " + context.profile() + " is absent from " + context.project());
        return profile.getSelection();
    }

    RepositoryStage selectStage(Map<Operations, Authored<OperationsProject>> projects, String requested) {
        var active = policy.getActiveStage();
        if (active != null && requested != null && !active.equals(requested))
            throw new CheckoutProblem("Requested stage " + requested + " conflicts with activeStage " + active);
        var selected = active == null ? requested : active;
        var contexts = projects.keySet().stream().map(Operations::id).toList();
        var eligible = policy.getStages().keySet().stream()
                .filter(name -> projects.values().stream().allMatch(project -> project.model().getStages().containsKey(name))).toList();
        if (selected == null && eligible.size() == 1) selected = eligible.getFirst();
        if (selected == null) {
            if (eligible.isEmpty()) throw new CheckoutProblem("No configured stage is supported by all selected Operations contexts " + contexts);
            throw new CheckoutProblem("Select a stage with -e/--environment: " + eligible + " for Operations contexts " + contexts);
        }
        if (!eligible.contains(selected))
            throw new CheckoutProblem("Stage is not configured for the selected Operations contexts " + contexts
                    + ": " + selected + "; eligible stages: " + eligible);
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

    private static CheckoutProblem releaseSelector(Release release) {
        return new CheckoutProblem("Select the release explicitly with resolve --release " + release.id());
    }

    private static CheckoutProblem groupRender(Release release) {
        return new CheckoutProblem("Rendering release " + release.id() + " is pending #149");
    }

    private Authored<GitOpsDescriptor> readDeploymentDocument(Path descriptor, Consumer<Map<?, ?>> preflight) throws IOException {
        var document = read(descriptor, GitOpsDescriptor.class,
                (values, name) -> GitOpsDescriptor.Create.FromStruct(values, name), preflight);
        var model = document.model();
        if (!GitOpsRepository.validName(model.getDeploymentId()))
            throw new CheckoutProblem("Invalid deploymentId: " + descriptor);
        return document;
    }

    Authored<GitOpsDescriptor> readDeployment(Deployment registration, Release release) throws IOException {
        return readDeployment(registration, release, null);
    }

    Authored<GitOpsDescriptor> readDeployment(Deployment registration, Release release, Consumer<Map<?, ?>> preflight)
            throws IOException {
        Path path = registration.descriptor();
        var descriptor = readDeploymentDocument(path, preflight);
        if (!registration.id().equals(descriptor.model().getDeploymentId()))
            throw new CheckoutProblem("deploymentId must match registered deployment " + registration.id() + ": " + path);
        if (release == null && descriptor.model().getApplicationPackage() == null)
            throw new DescriptorProblem(paths.root().relativize(path).toString(),
                    List.of("applicationPackage is required and must be a mapping"), false,
                    new CheckoutProblem("Missing independent Application Package selection"));
        return descriptor;
    }

    GitOpsRelease readRelease(Release release, Consumer<Map<?, ?>> preflight) throws IOException {
        return read(release.selection(), GitOpsRelease.class,
                (values, name) -> GitOpsRelease.Create.FromStruct(values, name), preflight).model();
    }

    Map<?, ?> releaseInput(Release release) throws IOException {
        return read(release.selection(), GitOpsRelease.class, (values, name) -> values).model();
    }

    List<Path> releaseFiles() {
        return releases.values().stream().map(Release::selection).toList();
    }

    Path releaseLock(String stage, String release) {
        return lockDirectory.resolve(stage).resolve("releases").resolve(release + ".lock");
    }

    Authored<OperationsProject> readProject(Operations context) throws IOException {
        return read(context.project(), OperationsProject.class, (values, name) -> OperationsProject.Create.FromStruct(values, name));
    }

    record Authored<T>(T model, Map<?, ?> input) {}

    private <T> Authored<T> read(Path file, Class<?> schema, BiFunction<Map<?, ?>, String, T> factory) throws IOException {
        return read(file, schema, factory, null);
    }

    private <T> Authored<T> read(Path file, Class<?> schema, BiFunction<Map<?, ?>, String, T> factory,
                                 Consumer<Map<?, ?>> preflight) throws IOException {
        paths.ownPath(file);
        Map<?, ?> input = null;
        try {
            if (writeSources.containsKey(file)) {
                var digest = MessageDigest.getInstance("SHA-256");
                try (var stream = new DigestInputStream(Files.newInputStream(CheckoutPaths.requireInput(file).toPath()), digest)) {
                    input = ModelFileLoader.readYaml(stream, file.toString());
                }
                String hash = HexFormat.of().formatHex(digest.digest());
                String previous = writeSources.putIfAbsent(file, hash);
                if (previous != null && !previous.equals(hash))
                    throw new CheckoutProblem("Release selection document changed during resolution: " + paths.root().relativize(file));
            } else {
                input = ModelFileLoader.readYaml(CheckoutPaths.requireInput(file));
            }
            if (preflight != null) preflight.accept(input);
            return new Authored<>(factory.apply(input, file.toString()), input);
        } catch (CheckoutProblem failure) {
            throw failure;
        } catch (Exception | LinkageError | AssertionError failure) {
            throw DescriptorDiagnostics.describe(schema, file.toFile(), paths.root().relativize(file).toString(), input, failure);
        }
    }
}
