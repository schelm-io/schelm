// SPDX-License-Identifier: Apache-2.0
package io.schelm.packaging;

import io.schelm.distribution.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class PackagePromoterTest {
    @TempDir Path temporary;
    private final ObjectMapper json = new ObjectMapper();
    private static final String JAR = "lib/component-9.0.0-rc.4.jar";

    private Map<String, byte[]> product(String version, boolean operator) throws Exception {
        Map<String, Object> data = new LinkedHashMap<>(Map.of("format", "1", "runtime", "1", "representation", "compiled",
                "kind", operator ? "operations" : "application", "id", "sample", "version", version, "jars", List.of(JAR),
                "roots", Map.of(operator ? "environment" : "application", Map.of("type", "never.loaded.Root", "jar", JAR))));
        if (!operator) {
            data.put("preparation", Map.of("mode", "trivial"));
            data.put("renderer", Map.of("type", "never.loaded.Renderer", "jar", JAR));
            data.put("requiresContracts", Map.of("example.shared", Map.of(
                    "artifact", "example:shared:1.0", "sha256", "0".repeat(64), "types", List.of("example.Shared"))));
            data.put("scripts", Map.of("directory", "render", "entries", List.of("main.render.groovy"), "helpers", List.of("helper.groovy")));
        }
        ProductDescriptor descriptor = ProductDescriptor.fromStruct(data, "test");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        // These are deliberately not loadable class files. Validation and promotion must remain data-only.
        try (ZipOutputStream jar = new ZipOutputStream(bytes)) {
            for (String name : List.of("never/loaded/Root.class", "never/loaded/Renderer.class", "META-INF/schelm/package.properties")) {
                jar.putNextEntry(new ZipEntry(name)); jar.write("version=9.0.0-rc.4\n".getBytes()); jar.closeEntry();
            }
        }
        Path component = temporary.resolve("original.jar"); Files.write(component, bytes.toByteArray());
        Path render = temporary.resolve("render"); Files.createDirectories(render);
        Files.writeString(render.resolve("main.render.groovy"), "throw new AssertionError('MUST NEVER EXECUTE')\r\n");
        Files.writeString(render.resolve("helper.groovy"), "System.exit(99)\n");
        var components = new ArrayList<ProductSbom.Artifact>();
        components.add(new ProductSbom.Artifact("original-component", JAR, component.toString(),
                new ProductSbom.Identity("example", "component", "9.0.0-rc.4", "pkg:maven/example/component@9.0.0-rc.4"), null, List.of()));
        var edges = new ArrayList<ProductSbom.Edge>();
        if (!operator) {
            components.add(new ProductSbom.Artifact("shared-contract", null, null,
                    new ProductSbom.Identity("example", "shared", "1.0", "pkg:maven/example/shared@1.0"),
                    null, List.of("shared contract")));
        }
        edges.add(new ProductSbom.Edge("original-component", operator ? List.of() : List.of("shared-contract")));
        var evidence = new ProductSbom.Evidence(new ProductSbom.Identity("example", "product", version,
                "pkg:maven/example/product@" + version + "?type=zip"), components, edges, List.of("original-component"));
        Map<String, byte[]> files = new TreeMap<>(); files.put(JAR, bytes.toByteArray());
        files.put(ProductDescriptor.PATH, descriptor.yaml());
        files.put(ProductSbom.PATH, ProductSbom.generate(descriptor, evidence, operator ? null : render));
        if (!operator) for (String name : List.of("main.render.groovy", "helper.groovy")) files.put("render/" + name, Files.readAllBytes(render.resolve(name)));
        return files;
    }
    private Path archive(Map<String, byte[]> files) throws Exception {
        Path path = Files.createTempFile(temporary, "source-", ".zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
            for (var file : files.entrySet()) { zip.putNextEntry(new ZipEntry(file.getKey())); zip.write(file.getValue()); zip.closeEntry(); }
        }
        return path;
    }
    private Map<String, byte[]> read(Path path) throws Exception {
        Map<String, byte[]> result = new TreeMap<>();
        try (ZipFile zip = new ZipFile(path.toFile())) {
            for (var e : Collections.list(zip.entries())) try (var in = zip.getInputStream(e)) { result.put(e.getName(), in.readAllBytes()); }
        }
        return result;
    }
    @Test void applicationAndOperatorRetainEveryExecutableByteAndOriginalComponentIdentity() throws Exception {
        for (boolean operator : List.of(false, true)) {
            Map<String, byte[]> files = product("1.2.0-rc.1", operator);
            Path source = archive(files); byte[] sourceBytes = Files.readAllBytes(source);
            var promoter = new PackagePromoter();
            var result = promoter.promote(source, "1.2.0", temporary.resolve(operator + "-final.zip"));
            var repeat = promoter.promote(source, "1.2.0", temporary.resolve(operator + "-repeat.zip"));
            assertArrayEquals(Files.readAllBytes(result.archive()), Files.readAllBytes(repeat.archive()));
            assertArrayEquals(sourceBytes, Files.readAllBytes(source));
            assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(result.archive()))), result.sha256());
            Map<String, byte[]> promoted = read(result.archive());
            assertEquals(files.keySet(), promoted.keySet());
            for (String name : files.keySet()) if (!Set.of(ProductDescriptor.PATH, ProductSbom.PATH).contains(name))
                assertArrayEquals(files.get(name), promoted.get(name), name);
            Map<String, Object> descriptor = ProductDescriptor.read(promoted.get(ProductDescriptor.PATH), "test").toStruct();
            descriptor.put("version", "1.2.0-rc.1");
            assertEquals(ProductDescriptor.read(files.get(ProductDescriptor.PATH), "test").toStruct(), descriptor);
            JsonNode before = json.readTree(files.get(ProductSbom.PATH)), after = json.readTree(promoted.get(ProductSbom.PATH));
            ((ObjectNode) after.path("metadata").path("component")).put("version", "1.2.0-rc.1").put("purl", "pkg:maven/example/product@1.2.0-rc.1?type=zip");
            assertEquals(before, after); // Entire component identities, external requirements and graph survive.
        }
    }
    @Test void unsupportedTransitionsAndRepresentationsLeaveNoOutput() throws Exception {
        int index = 0;
        for (String version : List.of("1.2.0", "1.2.0-SNAPSHOT", "1.2.0-RC1", "1.2.0-rc.0", "01.2.0-rc.1", "2.0.0-rc.1")) {
            Path source = archive(product(version, false)), output = temporary.resolve("rejected-" + index++ + ".zip");
            assertThrows(IllegalArgumentException.class, () -> new PackagePromoter().promote(source, "1.2.0", output));
            assertFalse(Files.exists(output));
        }
        Map<String, byte[]> files = product("1.2.0-rc.1", false);
        files.put(ProductDescriptor.PATH, new String(files.get(ProductDescriptor.PATH)).replace("compiled", "source").getBytes());
        Path source = archive(files), output = temporary.resolve("source-package.zip");
        assertThrows(IllegalArgumentException.class, () -> new PackagePromoter().promote(source, "1.2.0", output));
        assertFalse(Files.exists(output));
    }
    @Test void staleSubjectPurlProvidedHashAndDanglingGraphAreRejectedBeforePublication() throws Exception {
        for (String change : List.of("subject", "purl", "provided", "hash", "graph", "unknown-metadata", "missing-bom", "malformed", "malformed-bom", "trailing-json", "provides")) {
            var files = product("1.2.0-rc.1", false);
            JsonNode bom = json.readTree(files.get(ProductSbom.PATH));
            switch (change) {
                case "subject" -> ((ObjectNode) bom.path("metadata").path("component")).put("version", "stale");
                case "purl" -> ((ObjectNode) bom.path("metadata").path("component")).put("purl", "pkg:maven/example/product@stale?type=zip");
                case "provided" -> { for (JsonNode c : bom.path("components")) if ("shared-contract".equals(c.path("bom-ref").asText())) ((ObjectNode) c).put("version", "stale"); }
                case "hash" -> files.put(JAR, "changed".getBytes());
                case "provides" -> ((ObjectNode) bom.path("dependencies").get(0)).putArray("provides").add("missing");
                case "graph" -> ((ObjectNode) bom.path("dependencies").get(0)).put("ref", "missing");
                case "unknown-metadata" -> ((ObjectNode) bom.path("metadata")).put("timestamp", "2026-11-29T00:00:00Z");
            }
            files.put(ProductSbom.PATH, json.writeValueAsBytes(bom));
            if (change.equals("trailing-json")) files.put(ProductSbom.PATH, (new String(files.get(ProductSbom.PATH)) + "\n{}\n").getBytes());
            if (change.equals("malformed-bom")) files.put(ProductSbom.PATH, "{broken JSON".getBytes());
            if (change.equals("missing-bom")) files.remove(ProductSbom.PATH);
            if (change.equals("malformed")) files.put(ProductDescriptor.PATH, "invalid: [".getBytes());
            Path source = archive(files), output = temporary.resolve(change + ".zip");
            var failure = assertThrows(Exception.class, () -> new PackagePromoter().promote(source, "1.2.0", output), change);
            if (change.equals("malformed-bom") || change.equals("trailing-json")) {
                assertInstanceOf(IllegalArgumentException.class, failure);
                assertInstanceOf(IOException.class, failure.getCause());
            }
            assertFalse(Files.exists(output));
        }
    }
    @Test void standardDecimalIdentityEvidenceRetainsExactPrecisionAndDoesNotUnderflow() throws Exception {
        for (String confidence : List.of("0.123456789012345678901234567890123456789", "1e-1000")) {
            var files = product("1.2.0-rc.1", false);
            ObjectMapper exact = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
            JsonNode bom = exact.readTree(files.get(ProductSbom.PATH));
            ((ObjectNode) bom.path("components").get(0).path("evidence")).putArray("identity").addObject()
                    .put("field", "purl").put("confidence", new java.math.BigDecimal(confidence));
            files.put(ProductSbom.PATH, exact.writeValueAsBytes(bom));
            Path source = archive(files), output = Files.createTempDirectory(temporary, "numeric-").resolve("final.zip");
            new PackagePromoter().promote(source, "1.2.0", output);
            assertEquals(bom.path("components"), exact.readTree(read(output).get(ProductSbom.PATH)).path("components"));
        }
    }
    @Test void cleanupFailureOccursBeforePublicationAndLeavesNoDestination() throws Exception {
        Path source = archive(product("1.2.0-rc.1", false)), output = temporary.resolve("cleanup-failure.zip");
        byte[] before = Files.readAllBytes(source);
        var failure = new IOException("controlled workspace cleanup failure");
        var promoter = new PackagePromoter(workspace -> {
            assertFalse(Files.exists(output));
            throw failure;
        });
        assertSame(failure, assertThrows(IOException.class, () -> promoter.promote(source, "1.2.0", output)));
        assertFalse(Files.exists(output));
        assertArrayEquals(before, Files.readAllBytes(source));
        try (var files = Files.list(temporary)) {
            assertTrue(files.noneMatch(path -> path.getFileName().toString().startsWith(".schelm-promote-")));
        }
    }
    @Test void existingDestinationAndSourceAliasCannotBeOverwritten() throws Exception {
        Path source = archive(product("1.2.0-rc.1", false)); byte[] original = Files.readAllBytes(source);
        assertThrows(FileAlreadyExistsException.class, () -> new PackagePromoter().promote(source, "1.2.0", source));
        Path alias = temporary.resolve("alias.zip"); Files.createLink(alias, source);
        assertThrows(FileAlreadyExistsException.class, () -> new PackagePromoter().promote(source, "1.2.0", alias));
        assertArrayEquals(original, Files.readAllBytes(source));
    }
}
