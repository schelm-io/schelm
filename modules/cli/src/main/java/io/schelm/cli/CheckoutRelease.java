// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.api.ModelFileLoader;
import io.schelm.distribution.PackageResolver;
import io.schelm.distribution.PackageResolver.AdmissionAction;
import io.schelm.distribution.RepositoryAuthentication;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The complete checkout selection used by package-only resolve and paired member replay. */
record CheckoutRelease(CheckoutRepository.Release registration, String version, String repositoryUrl,
                       RepositoryStage stage, Path lock, Map<String, CheckoutSelection> members, List<Path> physicalInputs) {
    static CheckoutRelease select(CheckoutRepository repository, CheckoutRepository.Release release, String requested,
                                  CheckoutRepository.Deployment selectedMember)
            throws IOException {
        if (release.members().size() > PackageResolver.MAX_RELEASE_MEMBERS)
            throw new CheckoutProblem("Release " + release.id() + " supports at most " + PackageResolver.MAX_RELEASE_MEMBERS + " members");
        var sources = readSources(repository, release);
        var descriptors = new LinkedHashMap<CheckoutRepository.Deployment, GitOpsDescriptor>();
        var projects = new LinkedHashMap<CheckoutRepository.Operations, CheckoutRepository.Authored<OperationsProject>>();
        var inputs = new LinkedHashSet<Path>();
        var applications = new LinkedHashSet<Path>();
        var operators = new LinkedHashSet<Path>();
        for (String id : release.members()) {
            var deployment = repository.deployments.get(id);
            var descriptor = repository.readDeployment(deployment, release, authored -> {
                if (authored.containsKey("applicationPackage") || authored.containsKey("repository")
                        || authored.get("render") instanceof Map<?, ?> render && render.containsKey("output"))
                    throw new CheckoutProblem("Release " + release.id() + " member " + id + " (" + deployment.descriptor()
                            + ") cannot declare applicationPackage, repository or render.output");
            }).model();
            String path = descriptor.getModels().getApplication();
            if (!ModelFileLoader.isYaml(Path.of(path).toFile()))
                throw new CheckoutProblem("Release " + release.id() + " member " + id
                        + " requires a .yaml or .yml Application source: " + path);
            descriptors.put(deployment, descriptor);
            var context = repository.operations.get(deployment.context());
            var declared = new ArrayList<>(List.of(deployment.descriptor(), repository.source, context.project()));
            declared.addAll(repository.releaseFiles());
            declared.add(repository.paths.local(path));
            for (String value : descriptor.getModels().getInputs().values()) declared.add(repository.paths.local(value));
            var render = descriptor.getRender();
            if (render != null && render.getInputs() != null) declared.add(repository.paths.local(render.getInputs()));
            OperationsFilePlan.requireDistinct(declared);
            inputs.addAll(declared);
            for (String value : deployment.assignments().values()) inputs.add(repository.paths.local(value));
            var appSource = sources.locations().get(id);
            if ("file".equals(appSource.getScheme())) applications.add(Path.of(appSource));
            if (!projects.containsKey(context)) projects.put(context, repository.readProject(context));
        }

        var eligible = new LinkedHashMap<String, List<CheckoutRepository.Deployment>>();
        String scope = "release " + release.id();
        if (selectedMember != null) scope += " member " + selectedMember.id();
        var stage = repository.selectStage(requested, scope, name -> {
            var effective = descriptors.keySet().stream().filter(member -> member.eligibleOn(name)).toList();
            if (selectedMember != null && !effective.contains(selectedMember)) return selectedMember.exclusion(name);
            if (effective.isEmpty()) return "No eligible members; excluded by eligibleStages: " + release.members();
            for (var member : effective) {
                var context = repository.operations.get(member.context());
                var unsupported = CheckoutRepository.unsupportedStage(context, projects.get(context).model(), name);
                if (unsupported != null) return "Eligible member " + member.id() + ": " + unsupported;
            }
            eligible.put(name, effective);
            return null;
        });
        var lock = repository.releaseLock(stage.getName(), release.id());
        repository.paths.ownPath(lock);
        var members = new LinkedHashMap<String, CheckoutSelection>();
        var locks = new LinkedHashSet<Path>();
        locks.add(lock);
        for (var deployment : eligible.get(stage.getName())) {
            var context = repository.operations.get(deployment.context());
            var project = projects.get(context);
            var operator = repository.operatorSelection(context, project.model());
            var ops = CheckoutSelection.selection(repository.paths, operator);
            // Validate both locators using the same expansion as admission, without contacting sources.
            URI opsSource = PackageResolver.source(repository.paths.root(), project.model().getRepository(), ops);
            var selection = CheckoutSelection.create(repository, deployment, descriptors.get(deployment), context, project,
                    stage, sources.applications().get(deployment.id()), operator);
            var independentLock = selection.applicationLock();
            if (!Files.notExists(independentLock, LinkOption.NOFOLLOW_LINKS))
                throw new CheckoutProblem("Release " + release.id() + " member " + deployment.id()
                        + " has an independent Application lock: " + independentLock);
            repository.paths.ownPath(independentLock);
            var proofs = new ArrayList<>(selection.selectedPaths());
            Path renderInputs = descriptorRenderInputs(selection);
            if (renderInputs != null) proofs.add(renderInputs);
            repository.paths.ownPath(selection.operatorLock());
            locks.add(selection.operatorLock());
            OperationsFilePlan.requireDistinct(proofs);
            inputs.addAll(proofs);
            if ("file".equals(opsSource.getScheme())) operators.add(Path.of(opsSource));
            members.put(deployment.id(), selection);
        }
        var defaults = repository.scopes.registeredDefaults(repository.paths.root());
        OperationsFilePlan.requireSeparateInputs(repository.paths.root(), defaults, inputs);
        inputs.addAll(defaults);
        OperationsFilePlan.requireDistinct(List.copyOf(locks));
        var authoredInputs = List.copyOf(inputs);
        for (Path selectedLock : locks) RenderOutputPolicy.protectPath(selectedLock, authoredInputs);
        inputs.addAll(locks);
        var protectedInputs = List.copyOf(inputs);
        var operatorSources = List.copyOf(operators);
        for (Path application : applications) {
            RenderOutputPolicy.protectPath(application, protectedInputs);
            RenderOutputPolicy.protectPath(application, operatorSources);
        }
        for (Path operator : operators) RenderOutputPolicy.protectPath(operator, protectedInputs);
        inputs.addAll(applications);
        inputs.addAll(operators);
        return new CheckoutRelease(release, sources.version(), sources.repositoryUrl(), stage, lock,
                Collections.unmodifiableMap(members), List.copyOf(inputs));
    }

    private static Path descriptorRenderInputs(CheckoutSelection selection) throws IOException {
        var render = selection.deployment().getRender();
        return render == null || render.getInputs() == null ? null : selection.local(render.getInputs());
    }

    PackageResolver.ReleaseAdmission replay() {
        return admit(AdmissionAction.REPLAY, null, null);
    }

    RenderAdmission replayForRender() {
        return new RenderAdmission(this, replay());
    }

    static final class RenderAdmission {
        private final CheckoutRelease selection;
        private final PackageResolver.ReleaseAdmission admission;

        private RenderAdmission(CheckoutRelease selection, PackageResolver.ReleaseAdmission admission) {
            this.selection = selection;
            this.admission = admission;
        }

        PackageResolver.ReleaseAdmission proofFor(CheckoutRelease requested) {
            if (selection != requested)
                throw new CheckoutProblem("Release render requires Package proof from its exact checkout selection");
            return admission;
        }
    }

    Path output(GitOpsTarget request, String override) throws IOException {
        var repository = first().repository();
        Path destination = repository.releasePublicationRoot().resolve(registration.id()).resolve(stage.getName());
        if (override != null) {
            String advice = "Release output is directory-only. Omit --output or use "
                    + repository.paths.root().relativize(destination) + " in the checkout";
            if (override.isBlank() || RenderOutputPolicy.selectsStdout(override)) throw new CheckoutProblem(advice);
            try {
                if (!destination.equals(repository.paths.invocationPath(request.cwd().resolve(override).normalize())))
                    throw new CheckoutProblem(advice);
            } catch (InvalidPathException invalid) {
                throw new CheckoutProblem(advice, invalid);
            }
        }
        for (Path affected : RenderOutputPolicy.publicationFootprint(destination)) repository.paths.ownPath(affected);
        return destination;
    }

    void protectOutput(Path destination) throws IOException {
        var repository = first().repository();
        for (Path affected : RenderOutputPolicy.publicationFootprint(destination)) repository.paths.ownPath(affected);
        var protectedPaths = first().protectedPaths(destination, CheckoutSelection.Publication.RELEASE_RENDER);
        protectedPaths.addAll(physicalInputs);
        for (var group : repository.releases.values()) {
            Path location = repository.releasePublicationRoot().resolve(group.id());
            if (!group.equals(registration)) {
                protectedPaths.add(location);
            } else {
                for (String name : repository.policy.getStages().keySet())
                    if (!name.equals(stage.getName()))
                        protectedPaths.addAll(RenderOutputPolicy.publicationFootprint(location.resolve(name)));
            }
        }
        CheckoutSelection.protectPublication(repository.paths, destination, protectedPaths);
    }

    PackageResolver.ReleaseAdmission admit(AdmissionAction action, RepositoryAuthentication authentication,
                                           PackageResolver.BeforeLockWrite beforeWrite) {
        var selections = new LinkedHashMap<String, PackageResolver.MemberSelection>();
        members.forEach((name, input) -> selections.put(name, new PackageResolver.MemberSelection(
                input.application(), input.operatorPin(), input.operatorCheck())));
        var policy = stage.effectiveLock() == LockMode.REQUIRED ? PackageResolver.LockPolicy.REQUIRED
                : PackageResolver.LockPolicy.OPTIONAL;
        return PackageResolver.admitRelease(first().checkout(), stage.getName(), policy, registration.id(), version,
                repositoryUrl, lock, selections, action, authentication, beforeWrite);
    }

    PackageResolver.BeforeLockWrite writeGuard(GitOpsTarget request) throws IOException {
        protectLock();
        return beforeWrite(request, CheckoutRepository.Command.RESOLVE, null)::verify;
    }

    @FunctionalInterface
    interface WriteGuard {
        void verify() throws IOException;
    }

    WriteGuard outputGuard(GitOpsTarget request, Path destination) throws IOException {
        protectOutput(destination);
        return beforeWrite(request, CheckoutRepository.Command.RENDER, destination);
    }

    private WriteGuard beforeWrite(GitOpsTarget request, CheckoutRepository.Command command, Path destination)
            throws IOException {
        var documents = first().repository().releaseWriteSources();
        var paths = physicalPaths();
        String boundary = destination == null ? "during resolution" : "before publication";
        return () -> GitOpsRenderer.stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            var current = CheckoutRepository.select(request, command, true).release();
            if (!documents.equals(current.first().repository().releaseWriteSources()))
                throw new CheckoutProblem("Release selection documents changed " + boundary + ": " + registration.id());
            if (!stage.getName().equals(current.stage.getName()) || !members.keySet().equals(current.members.keySet())
                    || !version.equals(current.version) || !Objects.equals(repositoryUrl, current.repositoryUrl))
                throw new CheckoutProblem("Release selection changed " + boundary + ": " + registration.id());
            if (!paths.equals(current.physicalPaths()))
                throw new CheckoutProblem("Release input paths changed " + boundary + ": " + registration.id());
            if (destination == null) current.protectLock();
            else current.protectOutput(destination);
            return null;
        });
    }

    private Map<Path, Path> physicalPaths() throws IOException {
        var paths = new LinkedHashMap<Path, Path>();
        for (Path input : physicalInputs) paths.put(input, RenderOutputPolicy.resolvedPath(input));
        return paths;
    }

    private CheckoutSelection first() { return members.values().iterator().next(); }

    private void protectLock() throws IOException {
        first().repository().paths.ownPath(lock);
        RenderOutputPolicy.protectPath(lock, first().protectedPaths(lock, CheckoutSelection.Publication.RELEASE_LOCK));
    }

    record Sources(String version, String repositoryUrl, Map<String, PackageResolver.Selection> applications,
                   Map<String, URI> locations) {}

    /** Discover local neighbors for publication without imposing the neighboring group's admission rules. */
    static List<Path> localSources(CheckoutRepository repository, CheckoutRepository.Release release) throws IOException {
        var input = repository.releaseInput(release);
        if (!(input.get("members") instanceof Map<?, ?> members)) return List.of();
        String version = input.get("version") instanceof String text ? text : null;
        String repositoryUrl = input.get("repository") instanceof String text ? text : null;
        var paths = new ArrayList<Path>();
        for (Object value : members.values()) {
            if (!(value instanceof Map<?, ?> member)) continue;
            if (member.get("location") instanceof String locator) {
                if (!locator.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*")) {
                    paths.add(repository.paths.local(locator));
                } else if (locator.startsWith("file:")) {
                    var source = PackageResolver.source(repository.paths.root(), null,
                            new PackageResolver.Selection("release", "local", locator));
                    paths.add(Path.of(source));
                } else if (locator.startsWith("maven:")) {
                    addMavenInput(paths, repository, repositoryUrl, version, locator);
                }
            }
            if (member.get("module") instanceof String module)
                addMavenInput(paths, repository, repositoryUrl, version, "maven:" + module + ":" + version);
        }
        return paths;
    }

    private static void addMavenInput(List<Path> paths, CheckoutRepository repository, String repositoryUrl,
                                      String version, String locator) {
        if (repositoryUrl == null || !repositoryUrl.startsWith("file:")) return;
        try {
            var source = PackageResolver.source(repository.paths.root(), repositoryUrl,
                    new PackageResolver.Selection("release", version, locator));
            paths.add(Path.of(source));
        } catch (IllegalArgumentException invalidCoordinate) {
            // An invalid selection cannot name an exact ZIP. Keep its file repository protected.
            paths.add(Path.of(URI.create(repositoryUrl)));
        }
    }

    static Sources readSources(CheckoutRepository repository, CheckoutRepository.Release release) throws IOException {
        var model = repository.readRelease(release, input -> checkMembers(release, input.get("members")));
        String version = model.getVersion();
        if (!version.matches("\\S(?:[\\s\\S]*\\S)?") || version.codePoints().anyMatch(Character::isISOControl))
            throw new CheckoutProblem("Release " + release.id() + " requires a literal Package version in " + release.selection());
        var applications = new LinkedHashMap<String, PackageResolver.Selection>();
        var locations = new LinkedHashMap<String, URI>();
        for (String id : release.members()) {
            var member = model.getMembers().get(id);
            String context = "Release " + release.id() + " member " + id + " in " + release.selection();
            String locator = member.getModule() == null ? member.getLocation() : "maven:" + member.getModule() + ":" + version;
            try {
                var selection = CheckoutSelection.selection(repository.paths, member.getId(), version, locator);
                var source = PackageResolver.source(repository.paths.root(), model.getRepository(), selection);
                // Path.of also validates the platform's file URI syntax.
                if ("file".equals(source.getScheme())) Path.of(source);
                applications.put(id, selection);
                locations.put(id, source);
            } catch (IllegalArgumentException | IOException failure) {
                throw new CheckoutProblem(context + ": invalid Application Package locator or inconsistent version", failure);
            }
        }
        return new Sources(version, model.getRepository(), Collections.unmodifiableMap(applications),
                Collections.unmodifiableMap(locations));
    }

    private static void checkMembers(CheckoutRepository.Release release, Object authored) {
        if (!(authored instanceof Map<?, ?> members))
            throw new CheckoutProblem("Release " + release.id() + " needs a members mapping in " + release.selection());
        var missing = new LinkedHashSet<>(release.members());
        missing.removeAll(members.keySet());
        var extra = new LinkedHashSet<>(members.keySet());
        extra.removeAll(release.members());
        if (!missing.isEmpty() || !extra.isEmpty())
            throw new CheckoutProblem("Release " + release.id() + " members in " + release.selection()
                    + " differ from the catalog; missing " + missing + ", extra " + extra);
        for (String id : release.members()) {
            if (!(members.get(id) instanceof Map<?, ?> input)
                    || input.containsKey("module") == input.containsKey("location")
                    || !(input.get(input.containsKey("module") ? "module" : "location") instanceof String locator)
                    || locator.isBlank())
                throw new CheckoutProblem("Release " + release.id() + " member " + id + " in " + release.selection()
                        + " must declare exactly one nonblank module or location");
        }
    }
}
