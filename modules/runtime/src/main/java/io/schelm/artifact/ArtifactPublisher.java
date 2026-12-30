// SPDX-License-Identifier: Apache-2.0
package io.schelm.artifact;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashMap;
import java.util.List;

/** Complete generated-directory publication by one exclusive local writer. See PUBLICATION.md. */
public final class ArtifactPublisher {
    private static final LinkOption[] NO_LINKS = {LinkOption.NOFOLLOW_LINKS};
    private final Path destination;
    private final Path staging;
    private final Path backup;
    private final Move move;

    // Narrow package-private fault seam for the two directory renames.
    @FunctionalInterface interface Move { void apply(Path source, Path target) throws IOException; }

    /** Immutable publication footprint; planning normalizes paths without reading or changing the filesystem. */
    public record PublicationPaths(Path destination, Path staging, Path backup) {}

    public static PublicationPaths publicationPaths(Path directory) throws IOException {
        Path selected = directory.toAbsolutePath().normalize();
        if (selected.getParent() == null) throw new IOException("Output must not be a filesystem root");
        Path parent = selected.getParent();
        return new PublicationPaths(selected,
                parent.resolve("." + selected.getFileName() + ".schelm-staging"),
                parent.resolve("." + selected.getFileName() + ".schelm-backup"));
    }

    /** Command start: validate the area and remove old staging before caller-owned rendering. */
    public ArtifactPublisher(Path directory) throws IOException {
        this(directory, (source, target) -> Files.move(source, target, StandardCopyOption.ATOMIC_MOVE));
    }
    ArtifactPublisher(Path directory, Move move) throws IOException {
        PublicationPaths planned = publicationPaths(directory);
        Path parent = planned.destination().getParent().toRealPath();
        destination = parent.resolve(planned.destination().getFileName());
        staging = parent.resolve(planned.staging().getFileName());
        backup = parent.resolve(planned.backup().getFileName());
        this.move = move;
        requireDirectories();
        deleteTree(staging);
        requireNoBackup();
    }

    /** Absolute destination using the publication parent's physical path. */
    public Path destination() { return destination; }

    /** Check and stage finished content, then replace the entire destination. No rerendering. */
    public void publish(ArtifactSnapshot snapshot, List<ArtifactChecks.Request<?>> requiredChecks) throws IOException {
        ArtifactChecks.check(snapshot, requiredChecks).requireValid();
        requireConsistentDirectories(snapshot);
        requireDirectories();
        requireNoBackup();
        if (exists(staging)) throw new IOException("Staging already exists; start a new directory command: " + staging);
        Files.createDirectory(staging);
        for (Artifact artifact : snapshot.artifacts()) {
            Path file = staging.resolve(artifact.path());
            Files.createDirectories(file.getParent());
            try { Files.write(file, utf8(artifact.content())); }
            catch (CharacterCodingException failure) {
                throw new IOException("Cannot encode artifact as UTF-8: " + artifact.path() + "; staging=" + staging, failure);
            }
        }

        requireNoBackup();
        PublicationPhase phase = PublicationPhase.RETIRE_DESTINATION;
        try {
            if (exists(destination)) move.apply(destination, backup);
            phase = PublicationPhase.PROMOTE_STAGING;
            move.apply(staging, destination);
            phase = PublicationPhase.CLEANUP_BACKUP;
            deleteTree(backup);
        } catch (IOException | RuntimeException failure) {
            throw new FatalPublicationException(phase, destination, staging, backup, failure);
        }
    }

    public enum PublicationPhase {
        RETIRE_DESTINATION("rename destination to backup"),
        PROMOTE_STAGING("promote staging to destination"),
        CLEANUP_BACKUP("remove backup after promotion; new destination is complete; backup remains");
        private final String description;
        PublicationPhase(String description) { this.description = description; }
    }

    /** Replacement has begun: output may be missing/changed; retain directories for inspection. */
    public static final class FatalPublicationException extends IOException {
        private final PublicationPhase phase;
        private final Path destination;
        private final Path staging;
        private final Path backup;
        private FatalPublicationException(PublicationPhase phase, Path destination, Path staging, Path backup, Throwable cause) {
            super("Fatal directory publication failure during " + phase.description + "; destination=" + destination
                    + "; staging=" + staging + "; backup=" + backup
                    + ". Inspect retained directories before retrying; no rollback attempted", cause);
            this.phase = phase;
            this.destination = destination;
            this.staging = staging;
            this.backup = backup;
        }
        public PublicationPhase phase() { return phase; }
        public boolean committed() { return phase == PublicationPhase.CLEANUP_BACKUP; }
        public Path destination() { return destination; }
        public Path staging() { return staging; }
        public Path backup() { return backup; }
    }

    private void requireDirectories() throws IOException {
        for (Path path : List.of(destination, staging, backup))
            if (exists(path) && !Files.isDirectory(path, NO_LINKS))
                throw new IOException("Publication path must be a real directory, not a symlink/file: " + path);
    }
    private void requireNoBackup() throws IOException {
        if (exists(backup)) throw new IOException("Retained backup blocks publication; inspect/move/remove it before retrying: "
                + backup + "; destination=" + destination + "; staging=" + staging);
    }
    private static boolean exists(Path path) { return Files.exists(path, NO_LINKS); }
    /** No FOLLOW_LINKS: remove links themselves, never their targets. */
    private static void deleteTree(Path directory) throws IOException {
        if (!exists(directory)) return;
        Files.walkFileTree(directory, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir, IOException failure) throws IOException {
                if (failure != null) throw failure;
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }
    private static void requireConsistentDirectories(ArtifactSnapshot snapshot) throws IOException {
        var spellings = new LinkedHashMap<String, String>();
        for (Artifact artifact : snapshot.artifacts()) {
            String path = artifact.path();
            int slash = path.indexOf('/');
            while (slash >= 0) {
                String prefix = path.substring(0, slash);
                String previous = spellings.putIfAbsent(ArtifactPath.conflictKey(prefix), prefix);
                if (previous != null && !previous.equals(prefix))
                    throw new IOException("Output directory case alias: " + previous + " and " + prefix);
                slash = path.indexOf('/', slash + 1);
            }
        }
    }
    private static byte[] utf8(String content) throws CharacterCodingException {
        ByteBuffer bytes = StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).encode(java.nio.CharBuffer.wrap(content));
        byte[] result = new byte[bytes.remaining()];
        bytes.get(result);
        return result;
    }
}
