// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

import io.schelm.distribution.PackageResolver.AdmittedPackage;
import io.schelm.distribution.PackageResolver.LockPolicy;
import io.schelm.distribution.PackageResolver.PackagePin;
import io.schelm.distribution.PackageResolver.Selection;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;

import static io.schelm.distribution.PackageResolver.safe;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

/** Reviewed role pins and generated exact-selection evidence. */
final class PackageAdmissionFiles {
    private static final int MAX_PIN_BYTES = 16 * 1024;
    private static final int MAX_INDEX_ENTRIES = 4096;
    private static final int MAX_INDEX_BYTES = MAX_INDEX_ENTRIES * 130 + 128;

    private PackageAdmissionFiles() {}

    @FunctionalInterface
    interface CacheWrite<T> {
        T run() throws IOException;
    }

    static <T> T withWriter(Path root, CacheWrite<T> operation) throws IOException {
        Path cache = root.resolve(".schelm");
        PackageResolver.cacheDirectory(cache);
        Path writer = cache.resolve("resolution-writer");
        var writerEntry = entry(writer);
        if (writerEntry != null && !writerEntry.isRegularFile())
            throw new PackageVerificationException("Package cache writer path must be a regular file");
        try (var channel = FileChannel.open(writer, WRITE, CREATE, NOFOLLOW_LINKS);
             var acquired = channel.tryLock()) {
            if (acquired == null) throw busy();
            return operation.run();
        } catch (OverlappingFileLockException busy) {
            throw busy();
        }
    }

    private static PackageVerificationException busy() {
        return new PackageVerificationException("Another resolve owns this checkout's Package cache; retry when it finishes");
    }

    record Pin(String role, PackagePin input, Map<String, String> headers, byte[] original, String digest, boolean matches, boolean write) {
        Selection selection() { return input.selection(); }

        AdmittedPackage proof(Path root, PreparedProduct product) {
            return new AdmittedPackage(product, original != null || write ? root.relativize(input.path()) : null);
        }

        void checkUnchanged(Path root) throws IOException {
            checkPinPath(root, input.path(), false);
            if (!Arrays.equals(original, read(input.path(), MAX_PIN_BYTES)))
                throw new PackageVerificationException("Lock changed during resolution: " + safe(root.relativize(input.path()).toString()));
        }

        void publish(Path root, String hash) throws IOException {
            Path path = input.path();
            checkUnchanged(root);
            // A successful no-op leaves the reviewed file byte-for-byte intact.
            if (matches) return;
            checkPinPath(root, path, true);
            checkUnchanged(root);
            var entries = new TreeMap<>(headers);
            entries.put(role + ".sha256", hash);
            publishProperties(path, entries, "Schelm finished Package lock; review and commit with schelm-repo.yaml.", original == null, MAX_PIN_BYTES);
        }

    }

    record ReleasePin(Path path, byte[] original, Map<String, String> headers, String oldVersion,
                      Map<String, String> oldMembers, Map<String, String> oldDigests, boolean write) {
        String digest(Selection selection) {
            return selection.version().equals(oldVersion) ? oldDigests.get(selection.id()) : null;
        }

        AdmittedPackage proof(Path root, PreparedProduct product) {
            return new AdmittedPackage(product, original != null || write ? root.relativize(path) : null);
        }

        void checkUnchanged(Path root) throws IOException {
            checkPinPath(root, path, false);
            if (!Arrays.equals(original, read(path, MAX_PIN_BYTES)))
                throw new PackageVerificationException("Lock changed during resolution: " + safe(root.relativize(path).toString()));
        }

        Map<String, String> replacement(Map<String, PackageResolver.ReleaseMember> members) {
            var entries = new TreeMap<>(headers);
            var ids = new TreeMap<String, String>();
            members.forEach((name, member) -> {
                var product = member.pair().application().product();
                ids.put(name, product.descriptor().id());
                entries.put("members." + name + ".id", product.descriptor().id());
                entries.put("members." + name + ".sha256", product.archiveSha256());
            });
            if (headers.get("release.version").equals(oldVersion) && ids.equals(oldMembers)) return null;
            return entries;
        }

        StagedProperties stage(Path root, byte[] bytes) throws IOException {
            checkUnchanged(root);
            if (bytes == null) return null;
            checkPinPath(root, path, true);
            return stageProperties(path, bytes, original == null);
        }
    }

    static ReleasePin releasePin(Path root, Path path, String stage, LockPolicy policy, String target,
                                 String version, Map<String, Selection> members, boolean write) throws IOException {
        checkPinPath(root, path, false);
        String owner = "release lock " + safe(root.relativize(path).toString()) + " for stage " + safe(stage);
        var headers = new TreeMap<>(headers("release", stage, target));
        headers.put("release.version", version);
        byte[] original = read(path, MAX_PIN_BYTES);
        if (original == null) {
            if (policy == LockPolicy.REQUIRED && !write)
                throw new PackageVerificationException("Missing required " + owner + "; run schelm resolve with --write-lock");
            return new ReleasePin(path, null, headers, null, Map.of(), Map.of(), write);
        }

        var fields = properties(original, owner);
        for (var entry : headers("release", stage, target).entrySet())
            if (!entry.getValue().equals(fields.getProperty(entry.getKey())))
                throw new PackageVerificationException(owner + " differs from the selection at " + entry.getKey());
        String oldVersion = fields.getProperty("release.version");
        if (!literalIdentity(oldVersion)) throw new PackageVerificationException("Invalid release.version in " + owner);
        var ids = new TreeMap<String, String>();
        var byMember = new TreeMap<String, String>();
        for (String key : fields.stringPropertyNames()) {
            if (headers.containsKey(key)) continue;
            var parts = key.split("\\.", -1);
            if (parts.length != 3 || !parts[0].equals("members") || !PackageResolver.releaseName(parts[1]))
                throw new PackageVerificationException("Invalid member key in " + owner + ": " + safe(key));
            String value = fields.getProperty(key);
            if (parts[2].equals("id") && literalIdentity(value)) ids.put(parts[1], value);
            else if (parts[2].equals("sha256") && isDigest(value)) byMember.put(parts[1], value);
            else throw new PackageVerificationException("Invalid member entry in " + owner + ": " + safe(key));
        }
        if (ids.isEmpty() || !ids.keySet().equals(byMember.keySet()))
            throw new PackageVerificationException("Incomplete ID and SHA-256 member entries in " + owner);
        var byIdentity = new TreeMap<String, String>();
        ids.forEach((name, id) -> {
            String digest = byMember.get(name);
            String previous = byIdentity.putIfAbsent(id, digest);
            if (previous != null && !previous.equals(digest))
                throw new PackageVerificationException("Inconsistent SHA-256 pins for Application " + safe(id) + " in " + owner);
        });
        if (!write) {
            if (!version.equals(oldVersion))
                throw new PackageVerificationException(owner + " differs from the selection at release.version");
            if (!ids.keySet().equals(members.keySet()))
                throw new PackageVerificationException(owner + " has members " + ids.keySet() + "; expected " + members.keySet());
            for (var entry : members.entrySet())
                if (!entry.getValue().id().equals(ids.get(entry.getKey())))
                    throw new PackageVerificationException(owner + " differs from the selected Application ID for " + entry.getKey());
        }
        return new ReleasePin(path, original, headers, oldVersion, ids, byIdentity, write);
    }

    static boolean literalIdentity(String value) {
        return value != null && !value.isBlank() && value.equals(value.strip())
                && value.codePoints().noneMatch(Character::isISOControl);
    }

    private static Map<String, String> headers(String role, String stage, String target) {
        return Map.of("format", ProductDescriptor.FORMAT, "runtime", ProductDescriptor.RUNTIME, "lockFormat", "1",
                "scope", role, "target", target, "stage", stage);
    }

    static Pin pin(Path root, String role, String stage, LockPolicy policy, PackagePin input, boolean write) throws IOException {
        Path path = input.path();
        checkPinPath(root, path, false);
        String owner = label(role) + " " + safe(root.relativize(path).toString()) + " for stage " + safe(stage);
        var headers = new TreeMap<>(headers(role, stage, input.target()));
        headers.put(role + ".id", input.selection().id());
        headers.put(role + ".version", input.selection().version());
        if (input.profile() != null) headers.put("operations.profile", input.profile());

        byte[] original = read(path, MAX_PIN_BYTES);
        if (original == null) {
            if (policy == LockPolicy.REQUIRED && !write)
                throw new PackageVerificationException("Missing required " + owner + "; run schelm resolve with --write-lock for that role");
            return new Pin(role, input, headers, null, null, false, write);
        }

        var fields = properties(original, owner);
        String digestName = role + ".sha256";
        var expected = new HashSet<>(headers.keySet());
        expected.add(digestName);
        if (!fields.stringPropertyNames().equals(expected)
                || expected.stream().anyMatch(key -> fields.getProperty(key).isBlank()))
            throw new PackageVerificationException("Invalid fields in " + owner);
        String digest = fields.getProperty(digestName);
        if (!isDigest(digest)) throw new PackageVerificationException("Invalid SHA-256 pin in " + owner);
        var identity = Set.of(role + ".id", role + ".version");
        boolean matches = true;
        for (var entry : headers.entrySet()) {
            String key = entry.getKey();
            if (entry.getValue().equals(fields.getProperty(key))) continue;
            matches = false;
            if (!write || !identity.contains(key) && !key.equals("operations.profile"))
                throw new PackageVerificationException(owner + " differs from the selection at " + key
                        + "; review the selected scope and its explicit lock write");
        }
        if (identity.stream().anyMatch(key -> !headers.get(key).equals(fields.getProperty(key)))) digest = null;
        return new Pin(role, input, headers, original, digest, matches, write);
    }

    private static String label(String role) {
        return role.equals("operations") ? "Operations lock" : "Application lock";
    }

    private static void checkPinPath(Path root, Path path, boolean createParents) throws IOException {
        if (!path.isAbsolute() || !path.equals(path.normalize()) || !path.startsWith(root) || path.equals(root))
            throw new PackageVerificationException("Package lock must be inside the checkout");
        Path current = root;
        for (Path directory : root.relativize(path.getParent())) {
            current = current.resolve(directory);
            var directoryEntry = entry(current);
            if (directoryEntry == null && createParents) {
                try { Files.createDirectory(current); }
                catch (FileAlreadyExistsException concurrentCreation) {
                    // Verify the resulting directory before proceeding to its child.
                }
                directoryEntry = entry(current);
            }
            if (directoryEntry != null && (!directoryEntry.isDirectory() || entry(current.resolve(".git")) != null))
                throw new PackageVerificationException("Package lock directory must be an ordinary checkout directory: " + safe(current.toString()));
        }
        var pinEntry = entry(path);
        if (pinEntry != null && !pinEntry.isRegularFile())
            throw new PackageVerificationException("Package lock must be a regular file: " + safe(path.toString()));
    }

    static String selectionKey(String role, Selection selection, URI source) {
        // Store only the hash of the normalized source identity. A URL path may itself be sensitive.
        var fields = java.util.List.of(role, ProductDescriptor.FORMAT, ProductDescriptor.RUNTIME,
                selection.id(), selection.version(), source.toASCIIString(),
                selection.location().startsWith("maven:") ? selection.location() : "");
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            for (String field : fields) {
                byte[] bytes = field.getBytes(StandardCharsets.UTF_8);
                hash.update(java.nio.ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                hash.update(bytes);
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static final class Index {
        private final Path path;
        private Map<String, String> entries;
        private boolean dirty;

        Index(Path root) { path = root.resolve(".schelm/resolutions.properties"); }

        String find(String key) throws IOException {
            if (entries == null) {
                Path cache = path.getParent();
                var cacheEntry = entry(cache);
                if (cacheEntry != null && !cacheEntry.isDirectory())
                    throw new PackageVerificationException("Package cache must be an ordinary checkout directory");
                byte[] data = read(path, MAX_INDEX_BYTES);
                entries = new TreeMap<>();
                if (data != null) {
                    var fields = properties(data, "local Package selection index");
                    if (fields.size() > MAX_INDEX_ENTRIES)
                        throw new PackageVerificationException("Local Package selection index exceeds its entry limit");
                    for (String entry : fields.stringPropertyNames()) {
                        String digest = fields.getProperty(entry);
                        if (!isDigest(entry) || !isDigest(digest))
                            throw new PackageVerificationException("Invalid digest in local Package selection index");
                        entries.put(entry, digest);
                    }
                }
            }
            return entries.get(key);
        }

        void record(String key, String digest) {
            dirty |= entries.putIfAbsent(key, digest) == null;
        }

        void publish() throws IOException {
            try (var staged = stage()) {
                if (staged != null) staged.publish();
            }
        }

        StagedProperties stage() throws IOException {
            if (!dirty) return null;
            if (entries.size() > MAX_INDEX_ENTRIES)
                throw new PackageVerificationException("Local Package selection index exceeds its entry limit");
            byte[] data = evidenceBytes(path, entries, "Generated by schelm resolve. Keep with the local Package cache.", MAX_INDEX_BYTES);
            return stageProperties(path, data, false);
        }
    }

    private static boolean isDigest(String value) { return value.matches("[0-9a-f]{64}"); }

    private static byte[] read(Path path, int limit) throws IOException {
        var attributes = entry(path);
        if (attributes == null) return null;
        if (!attributes.isRegularFile())
            throw new PackageVerificationException("Package evidence must be a regular file: " + safe(path.toString()));
        try (var stream = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            byte[] data = stream.readNBytes(limit + 1);
            if (data.length > limit)
                throw new PackageVerificationException("Package evidence exceeds its size limit: " + safe(path.toString()));
            return data;
        }
    }

    private static BasicFileAttributes entry(Path path) throws IOException {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        } catch (NoSuchFileException absent) {
            return null;
        }
    }

    private static Properties properties(byte[] data, String owner) {
        try {
            return readProperties(new ByteArrayInputStream(data), owner);
        } catch (IOException | IllegalArgumentException failure) {
            throw new PackageVerificationException("Malformed " + owner, failure);
        }
    }

    private static void publishProperties(Path path, Map<String, String> entries, String comment, boolean create, int limit) throws IOException {
        try (var staged = stageProperties(path, evidenceBytes(path, entries, comment, limit), create)) {
            staged.publish();
        }
    }

    static byte[] releaseBytes(Path path, Map<String, String> entries) {
        if (entries == null) return null;
        return evidenceBytes(path, entries, "Schelm finished release lock; review and commit with the release selection.", MAX_PIN_BYTES);
    }

    private static byte[] evidenceBytes(Path path, Map<String, String> entries, String comment, int limit) {
        StringBuilder text = new StringBuilder("# ").append(comment).append('\n');
        entries.forEach((key, value) -> text.append(escape(key)).append('=')
                .append(escape(value)).append('\n'));
        byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > limit) throw new PackageVerificationException("Package evidence exceeds its size limit: " + safe(path.toString()));
        return bytes;
    }

    private static StagedProperties stageProperties(Path path, byte[] bytes, boolean create) throws IOException {
        Path temporary = Files.createTempFile(path.getParent(), ".evidence-", ".tmp");
        try {
            Files.write(temporary, bytes);
            return new StagedProperties(path, temporary, create);
        } catch (IOException | RuntimeException | Error failure) {
            PackageResolver.deleteTemporary(temporary, failure);
            throw failure;
        }
    }

    record StagedProperties(Path path, Path temporary, boolean create) implements AutoCloseable {
        void publish() throws IOException {
            if (create) Files.createLink(path, temporary);
            else Files.move(temporary, path, ATOMIC_MOVE, REPLACE_EXISTING);
        }

        @Override public void close() throws IOException { Files.deleteIfExists(temporary); }
    }
    private static Properties readProperties(InputStream stream, String source) throws IOException {
        Properties result = new Properties() {
            @Override public synchronized Object put(Object key, Object value) {
                if (containsKey(key)) throw new IllegalArgumentException("Duplicate property '" + key + "' in " + source);
                return super.put(key, value);
            }
        };
        result.load(new InputStreamReader(stream, StandardCharsets.UTF_8.newDecoder()));
        return result;
    }
    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
                .replace("=", "\\=").replace(":", "\\:").replace(" ", "\\ ").replace("#", "\\#").replace("!", "\\!");
    }
}
