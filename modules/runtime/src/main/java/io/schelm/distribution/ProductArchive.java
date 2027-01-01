// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.archivers.zip.UnicodePathExtraField;
import org.apache.commons.compress.archivers.zip.Zip64ExtendedInformationExtraField;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.jar.*;
import java.util.zip.CRC32;

/** Bounded preparation of the ordinary ZIP layout; never loads classes or executes archived input. */
public final class ProductArchive {
    static final long MAX_ARCHIVE_BYTES = 64L * 1024 * 1024;
    static final int MAX_ENTRIES = 4096;
    static final long MAX_ENTRY_BYTES = 64L * 1024 * 1024, MAX_TOTAL_BYTES = 128L * 1024 * 1024;
    static final int MAX_JAR_ENTRIES = 16384;
    static final int MAX_DESCRIPTOR_BYTES = 64 * 1024;
    static final long MAX_COMBINED_INNER_BYTES = 256L * 1024 * 1024;
    static final int MAX_COMBINED_INNER_ENTRIES = 32768;
    record Preparation(PreparedProduct product, Map<String, String> classes) {}
    private record Contents(ProductDescriptor descriptor, Map<String, String> hashes) {}
    /** Inner JAR work, charged during streaming. A release also charges each prepared product to its outer budget. */
    static final class Budget {
        private final long byteLimit;
        private final int entryLimit;
        private final Budget release;
        private long bytes;
        private int entries;

        Budget() { this(null); }

        Budget(Budget release) { this(MAX_COMBINED_INNER_BYTES, MAX_COMBINED_INNER_ENTRIES, release); }

        private Budget(long byteLimit, int entryLimit, Budget release) {
            this.byteLimit = byteLimit;
            this.entryLimit = entryLimit;
            this.release = release;
        }

        static Budget singleProduct() { return new Budget(); }
        static Budget release() { return new Budget(3 * MAX_COMBINED_INNER_BYTES, 3 * MAX_COMBINED_INNER_ENTRIES, null); }

        void entry(String name) {
            if (++entries > entryLimit) throw invalid("Excessive combined inner JAR entries", name);
            if (release != null) release.entry("release / " + name);
        }
        void requireBytes(long count, String name) {
            if (count > byteLimit - bytes) throw invalid("Excessive combined inner JAR expansion", name);
            if (release != null) release.requireBytes(count, "release / " + name);
        }
        void bytes(int count, String name) {
            requireBytes(count, name);
            bytes += count;
            if (release != null) release.bytes += count;
        }

        Budget withPartner(Budget operator) {
            return new Budget(MAX_COMBINED_INNER_BYTES - operator.bytes,
                    MAX_COMBINED_INNER_ENTRIES - operator.entries, this);
        }
    }
    private ProductArchive() {}

    /**
     * Validate one complete compiled product through the production preparation path.
     * No Package/Model code is loaded and no checkout, locator, lock or selected
     * counterpart is required. The fresh single-product budget has the same fixed
     * invocation ceiling as consumption; resolving a pair still shares one budget
     * across both products and performs their provided-contract/class checks.
     * All temporary materialization is removed before this method returns.
     *
     * @param archive the finished product ZIP
     * @throws IOException if the product cannot be read or temporary materialization cannot be removed
     * @throws IllegalArgumentException if the product fails the supported compiled-product contract
     */
    public static void validate(Path archive) throws IOException {
        Path temporary = Files.createTempDirectory("schelm-product-validation-");
        try {
            prepare(archive, temporary.resolve("product"), archive.toAbsolutePath().toUri().toString(), Budget.singleProduct());
        } finally { deleteTree(temporary); }
    }

    static Preparation prepare(Path archive, Path destination, String source, Budget budget) throws IOException {
        return prepare(archive, destination, source, budget, null);
    }

    static Preparation prepare(Path archive, Path destination, String source, Budget budget, String archiveSha256) throws IOException {
        directoryEnvelope(archive, MAX_ENTRIES);
        // Commons Compress eagerly creates entry objects. Bound the actual count with the JDK's
        // compact central-directory index first, even when the ordinary footer count understates it.
        try (java.util.zip.ZipFile index = new java.util.zip.ZipFile(archive.toFile())) {
            if (index.size() > MAX_ENTRIES) throw invalid("Excessive ZIP entries", archive.toString());
        }
        try (ZipFile zip = ZipFile.builder().setPath(archive).setCharset(StandardCharsets.US_ASCII)
                .setUseUnicodeExtraFields(false).get()) {
            List<ZipArchiveEntry> members = members(zip);
            if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
                Set<String> preparedPaths = preparedPaths(destination, members);
                Contents content = read(zip, members, destination, true, preparedPaths);
                Map<String, String> classes = validateJars(destination, content, budget);
                return new Preparation(new PreparedProduct(content.descriptor(), destination, source, content.hashes(), archiveSha256), classes);
            }
            Files.createDirectories(destination.getParent());
            Path staging = Files.createTempDirectory(destination.getParent(), ".prepare-");
            try {
                Contents content = read(zip, members, staging, false, null);
                Map<String, String> classes = validateJars(staging, content, budget);
                // Only a fully verified tree is promoted. Concurrent preparation is not supported.
                Files.move(staging, destination, StandardCopyOption.ATOMIC_MOVE);
                return new Preparation(new PreparedProduct(content.descriptor(), destination, source, content.hashes(), archiveSha256), classes);
            } finally { deleteTree(staging); }
        }
    }

    private static List<ZipArchiveEntry> members(ZipFile zip) {
        List<ZipArchiveEntry> result = new ArrayList<>(); Set<String> names = new HashSet<>();
        Map<String, String> spellings = new HashMap<>(); long total = 0;
        var entries = zip.getEntries();
        while (entries.hasMoreElements()) {
            ZipArchiveEntry entry = entries.nextElement();
            if (result.size() >= MAX_ENTRIES) throw invalid("Excessive ZIP entries", zip.toString());
            byte[] raw = entry.getRawName();
            for (byte value : raw) if (value <= 0) throw invalid("Nonportable ZIP name", entry.getName());
            String name = new String(raw, StandardCharsets.US_ASCII);
            if (!name.equals(entry.getName())) throw invalid("Aliased ZIP name", name);
            boolean directory = entry.isDirectory(); safePath(name, directory);
            String normalized = directory ? name.substring(0, name.length() - 1) : name;
            for (Path parent = Path.of(normalized); parent != null; parent = parent.getParent()) {
                String spelling = portable(parent);
                String previous = spellings.putIfAbsent(spelling.toLowerCase(Locale.ROOT), spelling);
                if (previous != null && !previous.equals(spelling)) throw invalid("Aliased ZIP parent path", name);
            }
            if (!names.add(normalized.toLowerCase(Locale.ROOT))) throw invalid("Duplicate/aliased ZIP path", name);
            long attrs = entry.getExternalAttributes(); int type = (int) (attrs >>> 28);
            if ((type != 0 && type != (directory ? 4 : 8)) || (attrs & 0x10) != 0 && !directory || (attrs & (8 | 0x40 | 0x400)) != 0)
                throw invalid("Links/nonregular ZIP members are unsupported", name);
            if ((entry.getRawFlag() & ~0x080e) != 0 || (entry.getMethod() != 0 && entry.getMethod() != 8) || !zip.canReadEntryData(entry))
                throw invalid("Unsupported ZIP flags or method", name);
            for (var extra : entry.getExtraFields())
                if (extra instanceof UnicodePathExtraField || extra instanceof Zip64ExtendedInformationExtraField)
                    throw invalid("Unsupported path/ZIP64 extra field", name);
            long size = entry.getSize(); total += size;
            if (size < 0 || size > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES
                    || (name.equals(ProductDescriptor.PATH) && size > MAX_DESCRIPTOR_BYTES)) throw invalid("Excessive ZIP expansion", name);
            if (directory && (size != 0 || entry.getCrc() != 0)) throw invalid("Nonempty ZIP directory", name);
            result.add(entry);
        }
        Set<String> files = new HashSet<>();
        for (ZipArchiveEntry entry : result) if (!entry.isDirectory()) files.add(entry.getName().toLowerCase(Locale.ROOT));
        for (ZipArchiveEntry entry : result) for (Path parent = Path.of(entry.getName()).getParent(); parent != null; parent = parent.getParent())
            if (files.contains(portable(parent).toLowerCase(Locale.ROOT))) throw invalid("ZIP file/directory alias", entry.getName());
        return result;
    }

    /** Single outer expansion: write fresh members or compare existing bytes directly, retaining JAR hashes in memory. */
    private static Contents read(ZipFile zip, List<ZipArchiveEntry> members, Path output, boolean reuse, Set<String> preparedPaths) throws IOException {
        Map<String, String> hashes = new HashMap<>(); Set<String> directories = new HashSet<>();
        byte[] descriptor = null; long total = 0;
        byte[] buffer = new byte[65536], comparison = reuse ? new byte[65536] : null;
        for (ZipArchiveEntry member : members) {
            String name = member.getName();
            if (member.isDirectory()) { directories.add(name.substring(0, name.length() - 1)); continue; }
            Path target = output.resolve(name);
            if (!reuse) Files.createDirectories(target.getParent());
            else if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) throw invalid("Missing prepared product member", name);
            MessageDigest digest = sha256(); CRC32 crc = new CRC32();
            ByteArrayOutputStream metadata = name.equals(ProductDescriptor.PATH) ? new ByteArrayOutputStream() : null;
            long count = 0;
            try (InputStream input = zip.getInputStream(member);
                 InputStream existing = reuse ? Files.newInputStream(target) : InputStream.nullInputStream();
                 OutputStream destination = reuse ? OutputStream.nullOutputStream() : Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
                for (int size; (size = input.read(buffer)) != -1;) {
                    count += size; total += size;
                    if (count > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES || (metadata != null && count > MAX_DESCRIPTOR_BYTES))
                        throw invalid("Excessive ZIP expansion", name);
                    if (reuse && (existing.readNBytes(comparison, 0, size) != size || !Arrays.equals(buffer, 0, size, comparison, 0, size)))
                        throw invalid("Modified prepared product member", name);
                    digest.update(buffer, 0, size); crc.update(buffer, 0, size); destination.write(buffer, 0, size);
                    if (metadata != null) metadata.write(buffer, 0, size);
                }
                if (reuse && existing.read() != -1) throw invalid("Modified prepared product member", name);
            }
            if (count != member.getSize() || crc.getValue() != member.getCrc()) throw invalid("ZIP member size/CRC differs", name);
            hashes.put(name, HexFormat.of().formatHex(digest.digest()));
            if (metadata != null) descriptor = metadata.toByteArray();
            for (Path parent = Path.of(name).getParent(); parent != null; parent = parent.getParent()) directories.add(portable(parent));
        }
        if (descriptor == null) throw invalid("Missing " + ProductDescriptor.PATH, output.toString());
        ProductDescriptor product = ProductDescriptor.read(descriptor, output.toString());
        Set<String> expected = product.files();
        if (hashes.containsKey("metadata/sbom.cdx.json")) expected.add("metadata/sbom.cdx.json");
        if (hashes.containsKey("LICENSE")) expected.add("LICENSE");
        if (!hashes.keySet().equals(expected)) throw invalid("Archive files differ from declared product membership", output.toString());
        Set<String> parents = new HashSet<>();
        for (String file : expected) for (Path parent = Path.of(file).getParent(); parent != null; parent = parent.getParent()) parents.add(portable(parent));
        if (!parents.containsAll(directories)) throw invalid("Undeclared archive directory", output.toString());
        if (reuse) {
            Set<String> paths = new HashSet<>(expected); paths.addAll(parents);
            if (!paths.equals(preparedPaths)) throw invalid("Modified prepared product membership", output.toString());
        }
        return new Contents(product, Map.copyOf(hashes));
    }
    private static Set<String> preparedPaths(Path directory, List<ZipArchiveEntry> members) throws IOException {
        if (Files.isSymbolicLink(directory) || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS))
            throw invalid("Modified prepared product root", directory.toString());
        Set<String> allowed = new HashSet<>();
        for (ZipArchiveEntry member : members) {
            String name = member.getName();
            allowed.add(member.isDirectory() ? name.substring(0, name.length() - 1) : name);
            for (Path parent = Path.of(name).getParent(); parent != null; parent = parent.getParent()) allowed.add(portable(parent));
        }
        Set<String> actual = new HashSet<>();
        try (var paths = Files.walk(directory)) {
            for (var iterator = paths.iterator(); iterator.hasNext();) {
                Path path = iterator.next();
                if (path.equals(directory)) continue;
                String name = portable(directory.relativize(path));
                if (Files.isSymbolicLink(path) || (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)))
                    throw invalid("Modified prepared product link/nonregular member", name);
                if (!allowed.contains(name)) throw invalid("Unexpected prepared product member", name);
                actual.add(name);
            }
        }
        return actual;
    }
    private static String portable(Path path) { return path.toString().replace(File.separatorChar, '/'); }

    private static Map<String, String> validateJars(Path directory, Contents content, Budget budget) throws IOException {
        ProductDescriptor descriptor = content.descriptor();
        Map<String, String> classes = new HashMap<>(); Set<String> hashes = new HashSet<>();
        byte[] buffer = new byte[65536];
        for (String name : descriptor.jars()) {
            Path path = directory.resolve(name);
            if (!hashes.add(content.hashes().get(name))) throw invalid("Duplicate JAR content in product", name);
            directoryEnvelope(path, MAX_JAR_ENTRIES);
            try (JarFile jar = new JarFile(path.toFile(), false)) {
                if (jar.size() > MAX_JAR_ENTRIES) throw invalid("Excessive inner JAR entries", name);
                Set<String> entries = new HashSet<>();
                byte[] manifestBytes = null; int count = 0; long total = 0;
                var enumeration = jar.entries();
                while (enumeration.hasMoreElements()) {
                    JarEntry entry = enumeration.nextElement(); String resource = entry.getName();
                    budget.entry(name);
                    if (++count > MAX_JAR_ENTRIES) throw invalid("Excessive inner JAR entries", name);
                    if (entry.isDirectory()) continue;
                    if (!entries.add(resource)) throw invalid("Duplicate JAR entry", resource);
                    if (resource.equals("META-INF/services/org.slf4j.spi.SLF4JServiceProvider")
                            || resource.equals("META-INF/services/ch.qos.logback.classic.spi.Configurator")
                            || resource.equals("META-INF/services/org.jboss.logging.LoggerProvider")
                            || resource.startsWith("ch/qos/logback/")
                            || resource.startsWith("org/slf4j/impl/")
                            || resource.startsWith("org/slf4j/simple/")
                            || resource.startsWith("org/slf4j/jul/")
                            || resource.startsWith("org/slf4j/bridge/")
                            || resource.startsWith("org/apache/logging/log4j/core/"))
                        throw invalid("Executable owns logging providers, configuration and bridges", name);
                    if (resource.equals("META-INF/INDEX.LIST")) throw invalid("Implicit JAR index is unsupported", name);
                    if (resource.matches("(?i)META-INF/[^/]+\\.(SF|RSA|DSA|EC)")) throw invalid("Signed JAR is unsupported", name);
                    if (resource.startsWith("META-INF/schelm/render/")) throw invalid("Hidden Package Script/helper resource is unsupported", resource);
                    boolean manifest = resource.equalsIgnoreCase("META-INF/MANIFEST.MF");
                    long size = entry.getSize(); total += size;
                    if (size < 0 || size > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES || (manifest && size > MAX_DESCRIPTOR_BYTES))
                        throw invalid("Excessive inner JAR expansion", name);
                    budget.requireBytes(size, name);
                    // Read bounded bytes with verification disabled: JarFile's implicit signature
                    // verifier otherwise reads its manifest before our expansion checks.
                    CRC32 crc = new CRC32(); long actual = 0;
                    ByteArrayOutputStream metadata = manifest ? new ByteArrayOutputStream() : null;
                    try (InputStream input = jar.getInputStream(entry)) {
                        for (int read; (read = input.read(buffer)) != -1;) {
                            actual += read; budget.bytes(read, resource);
                            if (actual > MAX_ENTRY_BYTES || actual > size || (manifest && actual > MAX_DESCRIPTOR_BYTES))
                                throw invalid("Excessive inner JAR expansion", resource);
                            crc.update(buffer, 0, read);
                            if (metadata != null) metadata.write(buffer, 0, read);
                        }
                    }
                    if (actual != size || crc.getValue() != entry.getCrc()) throw invalid("Inner JAR member size/CRC differs", resource);
                    if (metadata != null) {
                        if (manifestBytes != null) throw invalid("Ambiguous inner JAR manifest", name);
                        manifestBytes = metadata.toByteArray();
                    }
                    if (!resource.endsWith(".class")) continue;
                    if (resource.startsWith("META-INF/versions/")) throw invalid("Multi-release Package classes are unsupported", name);
                    String previous = classes.putIfAbsent(resource, name);
                    if (previous != null) throw invalid("Colliding class " + resource + " in " + previous, name);
                }
                if (manifestBytes != null) {
                    Manifest manifest;
                    try { manifest = new Manifest(new ByteArrayInputStream(manifestBytes)); }
                    catch (IOException failure) { throw new IllegalArgumentException("Invalid inner JAR manifest", failure); }
                    if (manifest.getMainAttributes().getValue("Class-Path") != null) throw invalid("Implicit JAR Class-Path is unsupported", name);
                    if (sealed(manifest.getMainAttributes()) || manifest.getEntries().values().stream().anyMatch(ProductArchive::sealed))
                        throw invalid("Sealed JAR is unsupported", name);
                }
            }
        }

        for (String[] role : new String[][]{{"applicationType", "applicationJar"}, {"environmentType", "environmentJar"}, {"renderEntryPoint", "rendererJar"}, {"preparerType", "preparerJar"}}) {
            String type = switch (role[0]) {
                case "applicationType" -> descriptor.applicationType();
                case "environmentType" -> descriptor.environmentType();
                case "preparerType" -> descriptor.preparerType();
                default -> descriptor.renderEntryPoint();
            };
            String owner = descriptor.roleJar(role[1]);
            if (type != null && !Objects.equals(owner, classes.get(type.replace('.', '/') + ".class")))
                throw invalid("Missing " + role[0] + " in its declared " + role[1], String.valueOf(owner));
        }
        for (var target : descriptor.targetOwners().entrySet()) {
            String actual = classes.get(target.getKey().replace('.', '/') + ".class");
            if (actual == null)
                throw invalid("Missing declared target class", target.getKey());
            if (!target.getValue().equals(actual))
                throw invalid("Wrong defining JAR for target " + target.getKey(),
                        "declared " + target.getValue() + ", actual " + actual);
        }
        for (var input : descriptor.inputs().values())
            if (!Objects.equals(input.getJar(), classes.get(input.getType().replace('.', '/') + ".class")))
                throw invalid("Missing input type in its declared defining JAR", input.getName());
        for (var view : descriptor.preparationViews())
            if (!Objects.equals(view.getJar(), classes.get(view.getType().replace('.', '/') + ".class")))
                throw invalid("Missing preparation view in its declared defining JAR", view.getType());
        for (var fragment : descriptor.schema().getRoots().getFragments().values())
            if (!Objects.equals(fragment.getJar(), classes.get(fragment.getType().replace('.', '/') + ".class")))
                throw invalid("Missing fragment type in its declared defining JAR", fragment.getAlias());
        descriptor.providesContracts().forEach((id, offer) -> {
            String member = "lib/" + ArtifactCoordinate.parse(offer.getArtifact()).fileName("jar");
            if (!member.equals(offer.getJar()))
                throw invalid("Contract offer must identify the original main JAR", id);
            for (String type : offer.getTypes()) {
                if (!member.equals(classes.get(type.replace('.', '/') + ".class")))
                    throw invalid("Missing contract anchor in its declared defining JAR", id + "/" + type);
            }
        });
        return Map.copyOf(classes);
    }
    private static boolean sealed(Attributes attributes) { return "true".equalsIgnoreCase(attributes.getValue("Sealed")); }

    /**
     * Allocation preflight only. Both readers allocate from footer metadata; the JDK additionally
     * honors ZIP64 counts before counting real entries. Bound that envelope before either reader.
     * ZIP record decoding, offsets, decompression and metadata interpretation belong to libraries.
     */
    private static void directoryEnvelope(Path archive, int maximumEntries) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(archive.toFile(), "r")) {
            long length = file.length();
            if (length > MAX_ARCHIVE_BYTES) throw invalid("Oversized Package archive", archive.toString());
            byte[] tail = new byte[(int) Math.min(length, 65557)];
            file.seek(length - tail.length); file.readFully(tail);
            int end = -1;
            for (int p = tail.length - 22; p >= 0; p--)
                if (u32(tail, p) == 0x06054b50L) { end = p; break; }
            if (end < 0 || end + 22L + u16(tail, end + 20) != tail.length) throw invalid("Invalid ZIP end directory", archive.toString());
            int count = u16(tail, end + 10);
            long offset = u32(tail, end + 16), size = u32(tail, end + 12), position = length - tail.length + end;
            // A locator is allowed without ordinary sentinel values by ZIP readers, so check it too.
            boolean zip64 = false;
            if (position >= 20) {
                byte[] signature = new byte[4]; file.seek(position - 20); file.readFully(signature);
                zip64 = u32(signature, 0) == 0x07064b50L;
            }
            if (zip64 || count == 65535 || offset == 0xffffffffL || size == 0xffffffffL
                    || u16(tail, end + 4) != 0 || u16(tail, end + 6) != 0 || u16(tail, end + 8) != count)
                throw invalid("ZIP64/multidisk archives are unsupported", archive.toString());
            if (count == 0 || count > maximumEntries || size > position || offset > position - size)
                throw invalid("Invalid/excessive ZIP directory", archive.toString());
        }
    }
    static void safePath(String name, boolean directory) { ProductPaths.safePath(name, directory); }
    private static int u16(byte[] data, int offset) { return (data[offset] & 255) | ((data[offset + 1] & 255) << 8); }
    private static long u32(byte[] data, int offset) { return Integer.toUnsignedLong(u16(data, offset) | (u16(data, offset + 2) << 16)); }
    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    private static IllegalArgumentException invalid(String reason, String detail) { return new IllegalArgumentException(reason + ": " + detail); }
    private static void deleteTree(Path directory) throws IOException {
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) return;
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }
}
