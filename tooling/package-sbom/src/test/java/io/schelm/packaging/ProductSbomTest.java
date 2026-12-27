// SPDX-License-Identifier: Apache-2.0
package io.schelm.packaging;

import io.schelm.distribution.ProductDescriptor;
import org.cyclonedx.model.*;
import org.cyclonedx.parsers.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

import static io.schelm.packaging.ProductSbom.*;
import static org.junit.jupiter.api.Assertions.*;

class ProductSbomTest {
    @TempDir Path temporary;
    private static final String LIBRARY = "lib/library.jar", HELPER = "lib/helper.jar";

    private ProductDescriptor descriptor(boolean external, boolean scripts) {
        Map<String, Object> data = new LinkedHashMap<>(Map.of("format", "1", "runtime", "1", "representation", "compiled",
                "kind", "application", "preparation", Map.of("mode", "trivial"), "id", "example", "version", "2",
                "jars", external ? List.of(LIBRARY) : List.of(LIBRARY, HELPER),
                "roots", Map.of("application", Map.of("type", "never.loaded.Root", "jar", LIBRARY)),
                "renderer", Map.of("type", "never.loaded.Renderer", "jar", LIBRARY)));
        if (external) data.put("provided", Map.of("operator", Map.of("id", "ops", "version", "3")));
        if (scripts) data.put("scripts", Map.of("directory", "render", "entries", List.of("main.render.groovy"), "helpers", List.of("Views.groovy")));
        return ProductDescriptor.fromStruct(data, "test producer");
    }

    private ProductSbom.Evidence evidence(boolean external) throws Exception {
        Files.writeString(temporary.resolve("library.jar"), "exact original library bytes");
        Files.writeString(temporary.resolve("helper.jar"), "exact original helper bytes");
        return new ProductSbom.Evidence(new Identity("example", "product", "2", "pkg:maven/example/product@2?type=zip"),
                List.of(new Artifact(LIBRARY, LIBRARY, temporary.resolve("library.jar").toString(),
                                new Identity("ordinary", "library", "1", "pkg:maven/ordinary/library@1"), null, List.of()),
                        new Artifact(external ? "provided-helper" : HELPER, external ? null : HELPER,
                                external ? null : temporary.resolve("helper.jar").toString(),
                                new Identity("ordinary", "helper", "1", "pkg:maven/ordinary/helper@1"), null,
                                external ? List.of("runtime") : List.of())),
                List.of(new Edge(LIBRARY, List.of(external ? "provided-helper" : HELPER)),
                        new Edge(external ? "provided-helper" : HELPER, List.of())), List.of(LIBRARY));
    }

    @Test void standardSubjectLogicalIdentityExactBytesAndSelectedGraph() throws Exception {
        var evidence = evidence(false);
        var descriptor = descriptor(false, false);
        byte[] bytes = generate(descriptor, evidence, null);
        Bom bom = new JsonParser().parse(bytes);
        Component subject = bom.getMetadata().getComponent();
        assertEquals("example", subject.getName()); assertEquals("2", subject.getVersion());
        assertEquals("pkg:maven/example/product@2?type=zip", subject.getPurl());
        assertNull(subject.getHashes()); assertFalse(subject.getIsExternal());
        assertNull(bom.getMetadata().getTimestamp()); assertNull(bom.getSerialNumber());
        Component library = component(bom, LIBRARY);
        assertEquals(Component.Type.LIBRARY, library.getType());
        assertEquals("pkg:maven/ordinary/library@1", library.getPurl());
        assertEquals(LIBRARY, library.getEvidence().getOccurrences().getFirst().getLocation());
        assertEquals("SHA-256", library.getHashes().getFirst().getAlgorithm());
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(temporary.resolve("library.jar")))),
                library.getHashes().getFirst().getValue());
        assertEquals(List.of(HELPER), dependencies(bom, LIBRARY));
        verify(archive(descriptor, evidence, null, bytes, Map.of()), evidence, null);
    }

    @Test void externalRequirementsStayRequiredWithoutClaimingProductBytes() throws Exception {
        var evidence = evidence(true);
        byte[] bytes = generate(descriptor(true, false), evidence, null);
        Bom bom = new JsonParser().parse(bytes);
        Component helper = component(bom, "provided-helper");
        assertTrue(helper.getIsExternal()); assertEquals(Component.Scope.REQUIRED, helper.getScope());
        assertNull(helper.getHashes()); assertNull(helper.getEvidence());
        assertEquals(List.of("provided-helper"), dependencies(bom, LIBRARY));
        Component operator = bom.getComponents().stream().filter(c -> c.getType() == Component.Type.APPLICATION).findFirst().orElseThrow();
        assertEquals("ops", operator.getName()); assertEquals("3", operator.getVersion());
        assertTrue(operator.getIsExternal()); assertNull(operator.getPurl()); assertNull(operator.getHashes());
        assertTrue(bom.getDependencies().stream().noneMatch(d -> d.getRef().equals(operator.getBomRef())));
    }

    @Test void executableFileComponentsUseExactTextAndRejectStaleMissingExtraAndModifiedInventory() throws Exception {
        var evidence = evidence(false);
        var descriptor = descriptor(false, true);
        Path render = temporary.resolve("render"); Files.createDirectories(render);
        Files.writeString(render.resolve("main.render.groovy"), "emit Views.result()\n");
        Files.writeString(render.resolve("Views.groovy"), "class Views {}\r\n");
        byte[] bytes = generate(descriptor, evidence, render);
        Bom bom = new JsonParser().parse(bytes);
        Component script = component(bom, "render/main.render.groovy");
        assertEquals(Component.Type.FILE, script.getType()); assertFalse(script.getIsExternal());
        assertNull(script.getPurl()); assertNull(script.getVersion());
        assertNull(script.getLicenses());
        verify(archive(descriptor, evidence, render, bytes, Map.of()), evidence, render);
        assertThrows(IllegalArgumentException.class, () -> verify(archive(descriptor, evidence, render, bytes,
                Map.of(LIBRARY, "modified".getBytes(StandardCharsets.UTF_8))), evidence, render));
        assertThrows(IllegalArgumentException.class, () -> verify(archive(descriptor, evidence, render, bytes,
                Map.of("lib/extra.jar", new byte[0])), evidence, render));
        assertThrows(IllegalArgumentException.class, () -> verify(archive(descriptor, evidence, render, bytes,
                Collections.singletonMap(HELPER, null)), evidence, render));
        Files.writeString(render.resolve("Views.groovy"), "class Views { /* changed */ }\n");
        byte[] changed = generate(descriptor, evidence, render);
        assertFalse(Arrays.equals(bytes, changed));
        assertThrows(IllegalArgumentException.class, () -> verify(archive(descriptor, evidence, render, bytes, Map.of()), evidence, render));
        verify(archive(descriptor, evidence, render, changed, Map.of()), evidence, render);
    }

    @Test void reorderingProducerEvidenceCannotChangeSerializedBytes() throws Exception {
        var original = evidence(false);
        var reordered = new ProductSbom.Evidence(original.subject(), original.artifacts().reversed(), original.dependencies().reversed(), original.roots());
        assertArrayEquals(generate(descriptor(false, false), original, null), generate(descriptor(false, false), reordered, null));
    }

    @Test void unavailableArtifactIdentityIsNeverInferredFromItsFilename() throws Exception {
        var original = evidence(false);
        var unknown = new Artifact(HELPER, HELPER, temporary.resolve("helper.jar").toString(), null, null, List.of());
        var evidence = new ProductSbom.Evidence(original.subject(), List.of(original.artifacts().getFirst(), unknown), original.dependencies(), original.roots());
        Component helper = component(new JsonParser().parse(generate(descriptor(false, false), evidence, null)), HELPER);
        assertEquals("helper.jar", helper.getName()); assertNull(helper.getVersion()); assertNull(helper.getPurl());
        assertNotNull(helper.getHashes()); assertNull(helper.getLicenses());
    }

    @Test void staleGraphAndInvalidSchemaAreRejected() throws Exception {
        var original = evidence(false);
        var modified = new ProductSbom.Evidence(original.subject(), original.artifacts(), List.of(new Edge(LIBRARY, List.of())), original.roots());
        byte[] bytes = generate(descriptor(false, false), original, null);
        assertThrows(IllegalArgumentException.class, () -> verify(archive(descriptor(false, false), original, null, bytes, Map.of()), modified, null));
        assertThrows(IllegalArgumentException.class, () -> validate("{\"bomFormat\":\"wrong\",\"specVersion\":\"1.7\"}".getBytes(StandardCharsets.UTF_8)));
        var dangling = new ProductSbom.Evidence(original.subject(), original.artifacts(), List.of(new Edge(LIBRARY, List.of("missing"))), original.roots());
        assertThrows(IllegalArgumentException.class, () -> generate(descriptor(false, false), dangling, null));
    }

    @Test void directPublicationMetadataIsPreservedAndCredentialUrlsAreOmitted() throws Exception {
        Path pom = temporary.resolve("evidence.pom");
        Files.writeString(pom, """
                <project><url>https://example.invalid/library</url>
                <scm><url>https://user:secret@example.invalid/source?token=secret</url></scm>
                <licenses><license><name>Fixture terms</name><url>https://example.invalid/license</url></license></licenses></project>
                """);
        var original = evidence(false);
        Artifact artifact = original.artifacts().getFirst();
        var withPom = new Artifact(artifact.ref(), artifact.location(), artifact.file(), artifact.identity(), pom.toString(), artifact.suppliedBy());
        var evidence = new ProductSbom.Evidence(original.subject(), List.of(withPom, original.artifacts().getLast()), original.dependencies(), original.roots());
        byte[] bytes = generate(descriptor(false, false), evidence, null);
        String text = new String(bytes, StandardCharsets.UTF_8);
        assertFalse(text.contains("secret"));
        Component library = component(new JsonParser().parse(bytes), LIBRARY);
        assertEquals("Fixture terms", library.getLicenses().getItems().getFirst().getLicense().getName());
        assertEquals(Set.of(ExternalReference.Type.WEBSITE, ExternalReference.Type.LICENSE),
                new HashSet<>(library.getExternalReferences().stream().map(ExternalReference::getType).toList()));
        Files.writeString(pom, "<!DOCTYPE project [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><project><url>&x;</url></project>");
        assertThrows(Exception.class, () -> generate(descriptor(false, false), evidence, null));
    }

    private static Component component(Bom bom, String ref) {
        return bom.getComponents().stream().filter(c -> c.getBomRef().equals(ref)).findFirst().orElseThrow();
    }
    private static List<String> dependencies(Bom bom, String ref) {
        return bom.getDependencies().stream().filter(d -> d.getRef().equals(ref)).findFirst().orElseThrow()
                .getDependencies().stream().map(Dependency::getRef).toList();
    }
    private Path archive(ProductDescriptor descriptor, ProductSbom.Evidence evidence, Path render, byte[] bom, Map<String, byte[]> overrides) throws Exception {
        Map<String, byte[]> files = new TreeMap<>();
        files.put(ProductDescriptor.PATH, descriptor.yaml()); files.put(ProductSbom.PATH, bom);
        for (Artifact a : evidence.artifacts()) if (a.location() != null) files.put(a.location(), Files.readAllBytes(Path.of(a.file())));
        if (render != null) for (List<String> names : List.of(descriptor.scriptEntries(), descriptor.scriptHelpers()))
            for (String name : names) files.put("render/" + name, Files.readAllBytes(render.resolve(name)));
        files.putAll(overrides);
        Path output = Files.createTempFile(temporary, "product-", ".zip");
        try (var zip = new ZipOutputStream(Files.newOutputStream(output))) {
            for (var file : files.entrySet()) if (file.getValue() != null) {
                ZipEntry entry = new ZipEntry(file.getKey()); entry.setTimeLocal(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
                zip.putNextEntry(entry); zip.write(file.getValue()); zip.closeEntry();
            }
        }
        return output;
    }
}
