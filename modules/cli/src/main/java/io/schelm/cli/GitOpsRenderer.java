// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.artifact.ArtifactChecks;
import io.schelm.artifact.ArtifactSnapshot;
import io.schelm.cli.CheckoutRepository.Command;
import io.schelm.distribution.PackageResolver;
import io.schelm.distribution.PackageResolver.AdmissionAction;
import io.schelm.distribution.ProductDescriptor;
import io.schelm.distribution.RepositoryAuthentication;
import io.schelm.cli.invocation.OpsInvocation;
import io.schelm.runtime.RenderRuntime;
import io.schelm.runtime.ScopedApplication;
import io.schelm.runtime.OperationsSources;
import io.schelm.targets.yaml.KubernetesDuplicateCheck;
import io.schelm.targets.yaml.KubernetesOwnership;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

import static com.blackbuild.klum.cli.KlumCli.checkCancellation;

/** Resolves a selected deployment and delegates rendering to the runtime. */
public final class GitOpsRenderer {
    private GitOpsRenderer() {}

    public static void resolve(File checkout) {
        resolve(checkout, null, null);
    }

    public static void resolve(File checkout, String deployment, RepositoryAuthentication authentication) {
        resolve(request(checkout, deployment, null), authentication);
    }

    /** Resolve an independent deployment or an intrinsic Operations scope. */
    public static PackageResolver.Admission resolve(GitOpsTarget request, RepositoryAuthentication authentication) {
        return resolve(request, authentication, false);
    }

    public static PackageResolver.Admission resolve(GitOpsTarget request, RepositoryAuthentication authentication,
                                                    boolean writeLock) {
        var target = CheckoutRepository.select(request, Command.RESOLVE);
        if (target.release() != null)
            throw new OperationFailure(OperationFailure.Stage.DESCRIPTOR,
                    new CheckoutProblem("Use resolveScope for a complete release proof"));
        return resolveIndependent(request, target.selected(), authentication, writeLock);
    }

    /** Resolve the explicit target and return its complete, typed proof. */
    public static PackageResolver.Resolution resolveScope(GitOpsTarget request, RepositoryAuthentication authentication,
                                                          boolean writeLock) {
        var target = CheckoutRepository.select(request, Command.RESOLVE, writeLock);
        var release = target.release();
        if (release == null) return resolveIndependent(request, target.selected(), authentication, writeLock);
        var guard = writeLock ? stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> release.writeGuard(request)) : null;
        var action = writeLock ? AdmissionAction.WRITE_LOCK : AdmissionAction.RESOLVE;
        return stage(OperationFailure.Stage.RESOLUTION, () -> release.admit(action, authentication, guard));
    }

    private static PackageResolver.Admission resolveIndependent(GitOpsTarget request, CheckoutSelection input,
                                                                RepositoryAuthentication authentication, boolean writeLock) {
        boolean paired = input.registration() != null;
        var guard = writeLock ? lockWriteGuard(request, input) : null;
        var action = writeLock ? AdmissionAction.WRITE_LOCK : AdmissionAction.RESOLVE;
        return stage(OperationFailure.Stage.RESOLUTION, () -> input.admit(paired, action, authentication, guard));
    }

    private static PackageResolver.BeforeLockWrite lockWriteGuard(GitOpsTarget request, CheckoutSelection input) {
        return stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            protectLock(input);
            var authored = new ArrayList<>(List.of(input.repository().source, input.projectFile()));
            if (input.descriptor() != null) authored.add(input.descriptor());
            var snapshots = new ArrayList<byte[]>();
            for (Path path : authored) snapshots.add(Files.readAllBytes(path));
            return () -> stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
                for (int i = 0; i < authored.size(); i++) {
                    Path path = authored.get(i);
                    input.repository().paths.ownPath(path);
                    if (!Arrays.equals(snapshots.get(i), Files.readAllBytes(path)))
                        throw new CheckoutProblem("Selection document changed during resolution: " + input.checkout().relativize(path));
                }
                var current = CheckoutRepository.select(request, Command.RESOLVE).selected();
                if (input.lockMode() != current.lockMode() || !input.stageName().equals(current.stageName())
                        || !input.operatorPin().equals(current.operatorPin())
                        || !Objects.equals(input.applicationPin(), current.applicationPin()))
                    throw new CheckoutProblem("Selected Package scope changed during resolution");
                protectLock(current);
                return null;
            });
        });
    }

    private static void protectLock(CheckoutSelection input) throws IOException {
        Path pin = input.ownedLock();
        input.repository().paths.ownPath(pin);
        RenderOutputPolicy.protectPath(pin, input.protectedPaths(pin, CheckoutSelection.Publication.LOCK));
    }

    public static void schemas(File checkout, String deployment) throws IOException {
        schemas(request(checkout, deployment, null));
    }

    public static void schemas(GitOpsTarget request) throws IOException {
        new SchemaExportService().export(CheckoutRepository.select(request, Command.SCHEMAS));
    }

    public static ArtifactSnapshot render(File checkout, String environmentName) {
        return render(request(checkout, null, environmentName));
    }

    public static ArtifactSnapshot render(GitOpsTarget request) {
        var target = CheckoutRepository.select(request, Command.RENDER);
        if (target.release() != null) {
            var release = target.release();
            return renderRelease(release, replayRelease(release)).snapshot();
        }
        var input = target.selected();
        return render(input, input.readScopedApplication());
    }

    private static GitOpsTarget request(File checkout, String deployment, String stage) {
        return new GitOpsTarget(Path.of("").toAbsolutePath(), checkout.getPath(), null, deployment, null, null, stage);
    }

    public static void renderTo(GitOpsTarget request, String output, PrintWriter out,
                         RenderOutputPolicy publisher) throws IOException {
        var target = CheckoutRepository.select(request, Command.RENDER);
        if (target.release() != null) {
            publishRelease(request, output, target.release(), publisher);
            return;
        }
        var input = target.selected();
        var scoped = input.readScopedApplication();
        Path destination = stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            if (output == null) return input.configuredOutput();
            if (RenderOutputPolicy.selectsStdout(output)) return null;
            if (output.isBlank()) throw new CheckoutProblem("An explicit output path must not be blank");
            return input.repository().paths.invocationPath(request.cwd().resolve(output).normalize());
        });
        List<Path> protectedInputs = destination == null ? List.of() : stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            input.requireOwnedOutput(destination);
            var exclusions = input.protectedPaths(destination, CheckoutSelection.Publication.RENDER);
            input.protectPublication(destination, exclusions);
            return exclusions;
        });
        if (destination != null)
            publisher.reportSelection(input.deployment().getDeploymentId(), input.stageName());
        if (destination != null && output == null && Files.notExists(destination.getParent())) {
            // A cold declared destination has no publisher state to prepare before rendering.
            // Avoid leaving a new stage directory after a failed render.
            var snapshot = render(input, scoped);
            stage(OperationFailure.Stage.OUTPUT_PREPARATION, () -> Files.createDirectories(destination.getParent()));
            publisher.publish(input.checkout(), destination, protectedInputs, out, () -> snapshot);
        } else {
            publisher.publish(input.checkout(), destination, protectedInputs, out, () -> render(input, scoped));
        }
    }

    private static void publishRelease(GitOpsTarget request, String override, CheckoutRelease release,
                                       RenderOutputPolicy publisher) throws IOException {
        try {
            checkCancellation();
            Path destination = stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> release.output(request, override));
            var admission = replayRelease(release);
            publisher.publishRelease(release, destination, () -> renderRelease(release, admission).snapshot());
        } catch (ReleaseRenderFailure failure) {
            throw failure;
        } catch (RuntimeException | LinkageError | AssertionError failure) {
            throw new ReleaseRenderFailure(release, null, List.of(), failure);
        }
    }

    private static PackageResolver.ReleaseAdmission replayRelease(CheckoutRelease release) {
        try {
            return stage(OperationFailure.Stage.LOCK, release::replay);
        } catch (OperationFailure failure) {
            throw new ReleaseRenderFailure(release, null, List.of(), failure);
        }
    }

    /** Runs an Operations command and returns its completed status. Owned failures propagate. */
    public static ExitStatus operations(OpsInvocation request, PrintWriter out) throws IOException {
        return new OperationsWorkbench().execute(request, out);
    }

    private static ArtifactSnapshot render(CheckoutSelection input, ScopedApplication scoped) {
        var resolved = stage(OperationFailure.Stage.LOCK, input::cached);
        return render(input, scoped, resolved, null);
    }

    /** Pass the one complete proof from this CheckoutRelease's replay, before or after preparing output. */
    static ReleaseArtifacts.Checked renderRelease(CheckoutRelease release, PackageResolver.ReleaseAdmission admitted) {
        checkCancellation();
        stage(OperationFailure.Stage.DESCRIPTOR, () -> {
            if (!release.registration().id().equals(admitted.release()) || !release.stage().getName().equals(admitted.stage())
                    || !release.version().equals(admitted.version())
                    || !List.copyOf(release.registration().members()).equals(List.copyOf(admitted.members().keySet())))
                throw new CheckoutProblem("Release render requires its complete ordered Package proof");
            admitted.members().keySet().forEach(ReleaseArtifacts::requirePortableRoot);
            return null;
        });
        var group = new ReleaseArtifacts();
        for (var member : admitted.members().entrySet()) {
            checkCancellation();
            String key = member.getKey();
            try {
                var input = release.members().get(key);
                var scoped = input.readScopedApplication(admitted.version());
                var targetInputs = new AtomicReference<List<KubernetesDuplicateCheck.Inputs>>();
                var checked = render(input, scoped, member.getValue().pair(),
                        (snapshot, requests) -> targetInputs.set(ReleaseArtifacts.targetInputs(requests)));
                stage(OperationFailure.Stage.RELEASE_AGGREGATION, () -> {
                    group.add(key, checked, targetInputs.get());
                    return null;
                });
            } catch (RuntimeException | LinkageError | AssertionError failure) {
                throw new ReleaseRenderFailure(release, key, List.of(), failure);
            }
        }
        checkCancellation();
        try {
            return stage(OperationFailure.Stage.RELEASE_AGGREGATION, group::finish);
        } catch (OperationFailure failure) {
            throw new ReleaseRenderFailure(release, null, group.sources(), failure);
        }
    }

    private static ArtifactSnapshot render(CheckoutSelection input, ScopedApplication scoped, PackageResolver.Admission resolved,
                                           BiConsumer<ArtifactSnapshot, List<ArtifactChecks.Request<?>>> afterChecks) {
        String environmentName = input.stageName();
        var application = resolved.application().product();
        var operator = resolved.operator().product();
        var metadata = application.metadata();
        var models = input.deployment().getModels();

        var sources = modelFiles(input, operator.descriptor(), scoped);

        var render = input.deployment().getRender();
        var context = stage(OperationFailure.Stage.RENDER_INPUTS, () -> {
            if (render != null && render.getInputs() != null) input.local(render.getInputs());
            return RenderSelectionResolver.resolve(input.checkout(), application,
                    render == null ? null : render.getInputs(), render == null ? null : render.getDefaultNamespace());
        });
        return RenderRuntime.render(application, operator, sources.operations(), sources.assignments(),
                sources.application(), input.checkout(), models.getInputs(), environmentName, context, List.of(),
                List.of(new KubernetesOwnership(new KubernetesOwnership.Context(
                        input.deployment().getDeploymentId(), metadata.getId(), metadata.getVersion(), environmentName)).step()),
                scoped, afterChecks);
    }

    static ModelFiles modelFiles(CheckoutSelection input, ProductDescriptor operator, ScopedApplication scoped) {
        return stage(OperationFailure.Stage.MODEL_SOURCES, () -> {
            var application = scoped == null
                    ? CheckoutPaths.requireInput(input.local(input.deployment().getModels().getApplication()))
                    : input.checkout().resolve(scoped.service().source()).toFile();
            var operations = new OperationsFilePlan(input, operator).select(input.stageName());
            operations.requireFiles();
            Path assignment = input.assignment();
            return new ModelFiles(application, operations.sources(),
                    assignment == null ? null : CheckoutPaths.requireInput(assignment));
        });
    }

    record ModelFiles(File application, OperationsSources operations, File assignments) {}

    static <T> T stage(OperationFailure.Stage phase, Callable<T> action) {
        try {
            return action.call();
        } catch (OperationFailure failure) {
            throw failure;
        } catch (Exception | LinkageError | AssertionError failure) {
            throw new OperationFailure(phase, failure);
        }
    }
}
