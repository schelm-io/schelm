// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.artifact.ArtifactPublisher;
import io.schelm.artifact.ArtifactSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayDeque;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Supplier;

import static com.blackbuild.klum.cli.KlumCli.checkCancellation;
import static io.schelm.cli.GitOpsRenderer.stage;

/** Completed-invocation output policy; Package rendering must finish before publication starts. */
public final class RenderOutputPolicy {
    private static final Logger LOG = LoggerFactory.getLogger(RenderOutputPolicy.class);

    public RenderOutputPolicy() { this(ArtifactPublisher::new); }
    @FunctionalInterface interface PublisherFactory { ArtifactPublisher open(Path directory) throws IOException; }
    private final PublisherFactory publishers;
    private final boolean reportStatus;
    // Package-private fault seam; production always uses the existing publisher.
    RenderOutputPolicy(PublisherFactory publishers) { this(publishers, true); }

    private RenderOutputPolicy(PublisherFactory publishers, boolean reportStatus) {
        this.publishers = publishers;
        this.reportStatus = reportStatus;
    }

    /** Returns an invocation's quiet policy with the same publisher factory. */
    public RenderOutputPolicy withoutStatus() {
        return new RenderOutputPolicy(publishers, false);
    }

    void reportSelection(String deployment, String stage) {
        if (reportStatus) LOG.info("Rendering deployment {}, stage {}", deployment, stage);
    }

    public void execute(File checkout, String environment, String output, PrintWriter out,
                        BiFunction<File, String, ArtifactSnapshot> renderer) throws IOException {
        publish(checkout.toPath(), output == null || selectsStdout(output) ? null : Path.of(output), List.of(), out,
                () -> renderer.apply(checkout, environment));
    }

    static boolean selectsStdout(String output) {
        return "-".equals(output);
    }

    void publish(Path checkout, Path output, List<Path> protectedInputs, PrintWriter out,
                 Supplier<ArtifactSnapshot> renderer) throws IOException {
        checkCancellation();
        try {
            if (output != null) protectPaths(checkout, output, protectedInputs);
        } catch (Exception failure) { throw new OperationFailure(OperationFailure.Stage.OUTPUT_PROTECTION, failure); }
        ArtifactPublisher publisher = output == null ? null : open(output);
        ArtifactSnapshot snapshot = renderer.get();
        checkCancellation();
        if (publisher == null) {
            stage(OperationFailure.Stage.OUTPUT, () -> {
                out.print(YamlStdout.content(snapshot));
                return null;
            });
        } else {
            publishDirectory(publisher, snapshot);
        }
        if (publisher != null && reportStatus) {
            int count = snapshot.artifacts().size();
            String displayedDestination = publisher.destination().toString().replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}]", "?");
            LOG.info("Published {} {} to {}", count, count == 1 ? "artifact" : "artifacts", displayedDestination);
        }
    }

    void publishRelease(CheckoutRelease release, Path output, Supplier<ArtifactSnapshot> renderer) throws IOException {
        checkCancellation();
        boolean needsParent = Files.notExists(output.getParent());
        if (!needsParent) protectRelease(release, output);
        String id = FailureDiagnostic.identifier(release.registration().id());
        String selectedStage = FailureDiagnostic.identifier(release.stage().getName());
        if (reportStatus) LOG.info("Rendering release {}, stage {}", id, selectedStage);
        ArtifactPublisher publisher;
        ArtifactSnapshot snapshot;
        if (needsParent) {
            snapshot = renderer.get();
            checkCancellation();
            protectRelease(release, output);
            checkCancellation();
            stage(OperationFailure.Stage.OUTPUT_PREPARATION, () -> Files.createDirectories(output.getParent()));
            publisher = open(output);
        } else {
            checkCancellation();
            publisher = open(output);
            snapshot = renderer.get();
        }
        publishDirectory(publisher, snapshot);
        if (reportStatus) {
            int count = snapshot.artifacts().size();
            LOG.info("Published {} {} for release {}, stage {} to {}", count, count == 1 ? "artifact" : "artifacts",
                    id, selectedStage, FailureDiagnostic.identifier(publisher.destination().toString(), 512));
        }
    }

    private static void protectRelease(CheckoutRelease release, Path output) {
        stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            release.protectOutput(output);
            return null;
        });
    }

    private ArtifactPublisher open(Path output) {
        return stage(OperationFailure.Stage.OUTPUT_PREPARATION, () -> publishers.open(output));
    }

    private static void publishDirectory(ArtifactPublisher publisher, ArtifactSnapshot snapshot) throws IOException {
        checkCancellation();
        try { publisher.publish(snapshot, List.of()); }
        catch (ArtifactPublisher.FatalPublicationException failure) { throw failure; }
        catch (Exception failure) { throw new OperationFailure(OperationFailure.Stage.OUTPUT, failure); }
    }

    static void protectPaths(Path checkout, Path output, List<Path> protectedInputs) throws IOException {
        protectCheckout(checkout, output);
        for (Path path : publicationFootprint(output)) protectPath(path, protectedInputs);
    }

    static List<Path> publicationFootprint(Path output) throws IOException {
        var planned = ArtifactPublisher.publicationPaths(output);
        return List.of(planned.destination(), planned.staging(), planned.backup());
    }

    static void protectPath(Path affected, List<Path> protectedInputs) throws IOException {
        Path conflict = conflictingProtectedPath(affected, protectedInputs);
        if (conflict != null)
            throw new CheckoutProblem("Output publication overlaps a protected checkout path: " + conflict);
    }

    static Path conflictingProtectedPath(Path affected, List<Path> protectedInputs) throws IOException {
        Path selected = resolvedPath(affected);
        for (Path protectedInput : protectedInputs) {
            Path original = protectedInput.toAbsolutePath().normalize();
            Path resolved = resolvedPath(original);
            if (overlaps(affected, original) || overlaps(selected, resolved)
                    || Files.exists(selected) && Files.exists(resolved) && Files.isSameFile(selected, resolved))
                return original;
        }
        return null;
    }

    static boolean samePortablePath(Path first, Path second) {
        return first.getNameCount() == second.getNameCount() && portableStartsWith(first, second);
    }

    static boolean overlaps(Path first, Path second) {
        return portableStartsWith(first, second) || portableStartsWith(second, first);
    }

    private static boolean portableStartsWith(Path path, Path parent) {
        if (!path.getRoot().equals(parent.getRoot()) || parent.getNameCount() > path.getNameCount()) return false;
        for (int i = 0; i < parent.getNameCount(); i++)
            if (!path.getName(i).toString().equalsIgnoreCase(parent.getName(i).toString())) return false;
        return true;
    }
    /** No part of the publisher's footprint may replace its checkout or product materialization. */
    static void protectCheckout(Path checkout, Path output) throws IOException {
        Path logicalRoot = checkout.toAbsolutePath().normalize();
        Path root = resolvedPath(checkout);
        Path cache = resolvedPath(checkout.resolve(".schelm"));
        for (Path affected : publicationFootprint(output)) {
            Path selected = resolvedPath(affected);
            if (logicalRoot.startsWith(affected) || root.startsWith(selected))
                throw new IllegalArgumentException("Output directory must not replace the checkout or an ancestor through its publication paths: " + affected);
            if (reservedCacheDescendant(root, selected)
                    || reservedCacheDescendant(logicalRoot, affected)
                    || selected.startsWith(cache))
                throw new IllegalArgumentException("Output directory must not replace checkout .schelm inputs through its publication paths: " + affected);
        }
    }

    // Reserve this technical first segment even before it exists, including case aliases.
    private static boolean reservedCacheDescendant(Path checkout, Path selected) {
        return selected.startsWith(checkout) && selected.getNameCount() > checkout.getNameCount()
                && checkout.relativize(selected).getName(0).toString().equalsIgnoreCase(".schelm");
    }

    // Match publisher normalization, resolving aliases even when the destination does not exist yet.
    static Path resolvedPath(Path requested) throws IOException {
        Path existing = requested.toAbsolutePath().normalize();
        var suffix = new ArrayDeque<Path>();
        while (!Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            suffix.addFirst(existing.getFileName());
            existing = existing.getParent();
        }
        Path resolved = existing.toRealPath();
        for (Path component : suffix) resolved = resolved.resolve(component);
        return resolved.normalize();
    }

}
