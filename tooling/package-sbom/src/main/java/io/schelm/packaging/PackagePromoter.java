// SPDX-License-Identifier: Apache-2.0
package io.schelm.packaging;

import io.schelm.distribution.ProductArchive;
import io.schelm.distribution.ProductDescriptor;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.*;

/** Local producer operation on a finished product. Never resolves dependencies or loads Package code. */
public final class PackagePromoter {
    // Promotion's supported local input ceiling; the shared validator owns the physical product contract.
    private static final long MAX_INPUT = 64L * 1024 * 1024;
    private static final Pattern CANDIDATE = Pattern.compile("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)-rc\\.([1-9][0-9]*)");
    public static final class InputFailure extends IOException {
        InputFailure(Throwable cause) { super("Cannot read promotion source", cause); }
    }
    private static InputStream input(Path source) throws IOException {
        try { return Files.newInputStream(source); }
        catch (IOException failure) { throw new InputFailure(failure); }
    }
    private static long inputSize(Path source) throws IOException {
        try { return Files.size(source); }
        catch (IOException failure) { throw new InputFailure(failure); }
    }
    private static int readInput(InputStream input, byte[] buffer) throws IOException {
        try { return input.read(buffer); }
        catch (IOException failure) { throw new InputFailure(failure); }
    }
    public record Result(String kind, String id, String version, Path archive, String sha256) {}
    @FunctionalInterface interface WorkspaceCleanup { void delete(Path workspace) throws IOException; }
    private final WorkspaceCleanup cleanup;
    public PackagePromoter() { this(PackagePromoter::deleteWorkspace); }
    // Small fault seam for the pre-publication cleanup boundary, not a recovery/publisher abstraction.
    PackagePromoter(WorkspaceCleanup cleanup) { this.cleanup = cleanup; }

    public Result promote(Path source, String targetVersion, Path output) throws Exception {
        Path destination = output.toAbsolutePath().normalize();
        if (destination.getFileName() == null || !destination.getFileName().toString().endsWith(".zip"))
            throw new InvalidPathException(output.toString(), "Promotion output must end in .zip");
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(destination.toString());
        if (!Files.isRegularFile(source)) throw new InputFailure(new NoSuchFileException(source.toString()));
        require(inputSize(source) <= MAX_INPUT, "Excessive promotion source size");
        Path workspace = Files.createTempDirectory("schelm-promotion-");
        Path staging = null;
        try {
            // Own one bounded snapshot across validation, metadata work and preservation checks.
            Path snapshot = workspace.resolve("source.zip");
            try (InputStream in = input(source); OutputStream out = Files.newOutputStream(snapshot)) {
                byte[] buffer = new byte[65536]; long count = 0;
                for (int n; (n = readInput(in, buffer)) != -1;) {
                    cancelled(); count += n;
                    require(count <= MAX_INPUT, "Excessive promotion source size"); out.write(buffer, 0, n);
                }
            }
            ProductArchive.validate(snapshot);
            ProductDescriptor original;
            try (ZipFile zip = new ZipFile(snapshot.toFile()); InputStream in = zip.getInputStream(zip.getEntry(ProductDescriptor.PATH))) {
                original = ProductDescriptor.read(in.readAllBytes(), source.toString());
            }
            var candidate = CANDIDATE.matcher(original.version());
            require(candidate.matches() && original.version().substring(0, original.version().indexOf("-rc.")).equals(targetVersion),
                    "Supported transition is X.Y.Z-rc.N to the same X.Y.Z (N >= 1)");
            Map<String, Object> changed = original.toStruct(); changed.put("version", targetVersion);
            ProductDescriptor promoted = ProductDescriptor.fromStruct(changed, "promotion target");
            Map<String, byte[]> metadata = Map.of(ProductDescriptor.PATH, promoted.yaml(),
                    ProductSbom.PATH, ProductSbom.promote(snapshot, original, promoted));
            cancelled();
            staging = Files.createTempFile(destination.getParent(), ".schelm-promote-", ".zip");
            try (ZipFile sourceZip = new ZipFile(snapshot.toFile());
                 ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(staging))) {
                zip.setLevel(9);
                for (String name : files(sourceZip)) {
                    cancelled();
                    ZipEntry entry = new ZipEntry(name);
                    entry.setTimeLocal(LocalDateTime.of(2000, 1, 1, 0, 0));
                    zip.putNextEntry(entry);
                    if (metadata.containsKey(name)) zip.write(metadata.get(name));
                    else try (InputStream in = sourceZip.getInputStream(sourceZip.getEntry(name))) { in.transferTo(zip); }
                    zip.closeEntry();
                }
            }
            ProductArchive.validate(staging);
            ProductSbom.verifyFinished(staging);
            verifyPreservation(snapshot, staging);
            String hash;
            try (InputStream in = Files.newInputStream(staging)) {
                var digest = MessageDigest.getInstance("SHA-256");
                in.transferTo(new java.security.DigestOutputStream(OutputStream.nullOutputStream(), digest));
                hash = HexFormat.of().formatHex(digest.digest());
            }
            Result result = new Result(promoted.kind(), promoted.id(), promoted.version(), destination, hash);
            // All fallible workspace cleanup happens before publication; success has no cleanup left to fail.
            cleanup.delete(workspace); workspace = null;
            cancelled();
            if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(destination.toString());
            // Same-filesystem atomic publication. Concurrent writers to the same output are unsupported.
            Files.move(staging, destination, StandardCopyOption.ATOMIC_MOVE);
            staging = null;
            return result;
        } finally {
            if (staging != null) Files.deleteIfExists(staging);
            if (workspace != null) deleteWorkspace(workspace);
        }
    }

    private static SortedSet<String> files(ZipFile zip) {
        SortedSet<String> names = new TreeSet<>();
        for (var entry : Collections.list(zip.entries())) if (!entry.isDirectory()) names.add(entry.getName());
        return names;
    }
    private static void verifyPreservation(Path original, Path promoted) throws IOException {
        try (ZipFile before = new ZipFile(original.toFile()); ZipFile after = new ZipFile(promoted.toFile())) {
            Set<String> names = files(before);
            require(names.equals(files(after)), "Promotion changed product membership");
            byte[] left = new byte[65536], right = new byte[65536];
            for (String name : names) {
                if (Set.of(ProductDescriptor.PATH, ProductSbom.PATH).contains(name)) continue;
                try (InputStream a = before.getInputStream(before.getEntry(name)); InputStream b = after.getInputStream(after.getEntry(name))) {
                    int size;
                    do {
                        cancelled(); size = a.readNBytes(left, 0, left.length);
                        int other = b.readNBytes(right, 0, right.length);
                        require(size == other && Arrays.equals(left, 0, size, right, 0, other), "Promotion changed component bytes: " + name);
                    } while (size != 0);
                }
            }
        }
    }
    private static void deleteWorkspace(Path workspace) throws IOException {
        try (var paths = Files.walk(workspace)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }
    private static void cancelled() {
        if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException("Promotion interrupted");
    }
    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }
}
