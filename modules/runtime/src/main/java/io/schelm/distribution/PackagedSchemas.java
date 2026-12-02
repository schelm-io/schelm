// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

import io.schelm.api.EnvironmentProvider;
import io.schelm.artifact.Artifact;
import io.schelm.artifact.ArtifactSnapshot;
import io.schelm.distribution.schema.RootDeclaration;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.jar.JarFile;

/** Data-only extraction from verified products; no selected classes, generators or Models are loaded. */
public final class PackagedSchemas {
    public static final String PREFIX = "META-INF/schelm/json-schema/";
    private static final int MAX_RESOURCE_BYTES = 4 * 1024 * 1024;
    private static final int MAX_TOTAL_BYTES = 16 * 1024 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private record Resource(String owner, String name, String text, JsonNode json) {}
    private final Map<String, Resource> resources = new TreeMap<>();
    private int totalBytes;

    /** Deliberately exposed facts, rather than arbitrary underlying exception messages. */
    public static final class SchemaProblem extends IllegalArgumentException {
        private final String owner, resource, problem, conflictingOwner;
        SchemaProblem(String owner, String resource, String problem, Throwable cause) {
            this(owner, resource, problem, null, cause);
        }
        SchemaProblem(String owner, String resource, String problem, String conflictingOwner, Throwable cause) {
            super(problem + ": " + owner + " / " + resource, cause);
            this.owner = owner; this.resource = resource; this.problem = problem; this.conflictingOwner = conflictingOwner;
        }
        public String owner() { return owner; }
        public String resource() { return resource; }
        public String problem() { return problem; }
        public String conflictingOwner() { return conflictingOwner; }
    }

    public static ArtifactSnapshot extract(PackageResolver.Resolved products, Map<String, byte[]> hostSchemas) {
        var export = new PackagedSchemas();
        hostSchemas.forEach((name, bytes) -> export.add("ScHelm CLI", name, bytes));
        // The base provider and its typed body operations belong to the trusted host API.
        for (String name : List.of("io.schelm.api.EnvironmentProvider.schema.json",
                "io.schelm.api.KafkaDeploymentInput.schema.json",
                "io.schelm.api.KafkaDeploymentInput.builder-body.schema.json")) {
            export.add("ScHelm API", name, trusted(EnvironmentProvider.class, name));
        }
        export.product(products.application(), true);
        export.product(products.operator(), false);
        export.resources.values().forEach(resource -> export.references(resource, resource.json()));
        return new ArtifactSnapshot(export.resources.values().stream().map(resource ->
                new Artifact(resource.name(), "application/schema+json", resource.text(), List.of())).toList(), List.of());
    }

    /** Read a fixed resource from the trusted host, including from the ordinary shaded executable. */
    public static byte[] trusted(Class<?> owner, String name) {
        try (InputStream stream = owner.getResourceAsStream("/" + PREFIX + name)) {
            if (stream == null) throw problem(owner.getName(), name, "Missing trusted schema", null);
            return read(stream, owner.getName(), name);
        } catch (IOException failure) { throw problem(owner.getName(), name, "Cannot read trusted schema", failure); }
    }

    private void product(PreparedProduct product, boolean application) {
        var descriptor = product.descriptor();
        String identity = descriptor.kind() + " Package " + descriptor.id() + ":" + descriptor.version();
        var roots = descriptor.schema().getRoots();
        RootDeclaration required = application ? roots.getApplication() : roots.getEnvironment();
        String rootResource = required.getType() + ".schema.json";
        if (!required.getSchemas().contains(rootResource))
            throw problem(identity, rootResource, "Root authoring resource is not declared in roots schemas", null);
        // Every declared concrete input root must have its authoring schema in the selected owner.
        for (RootDeclaration input : Arrays.asList(roots.getEnvironments(), roots.getOverrides())) {
            if (input == null) continue;
            String name = input.getType() + ".schema.json";
            boolean declared = Arrays.asList(roots.getApplication(), roots.getEnvironment(), roots.getEnvironments(), roots.getOverrides())
                    .stream().filter(Objects::nonNull).anyMatch(root -> root.getJar().equals(input.getJar()) && root.getSchemas().contains(name));
            if (!declared) throw problem(identity, name, "Concrete Environment input authoring resource is not declared in its owning JAR", null);
        }
        // A shared owner/list can occur in two root roles; read each exact member once.
        Set<String> seen = new HashSet<>();
        for (var root : descriptor.authoringDeclarations()) {
            for (String name : root.getSchemas()) {
                String key = root.getJar() + "/" + name;
                if (!seen.add(key)) continue;
                String owner = identity + " / " + root.getJar();
                try (JarFile jar = new JarFile(product.directory().resolve(root.getJar()).toFile())) {
                    var entry = jar.getJarEntry(PREFIX + name);
                    if (entry == null || entry.isDirectory())
                        throw problem(owner, name, "Missing declared schema in its owning JAR", null);
                    try (InputStream stream = jar.getInputStream(entry)) { add(owner, name, read(stream, owner, name)); }
                } catch (IOException failure) { throw problem(owner, name, "Cannot read declared schema", failure); }
            }
        }
    }

    private static byte[] read(InputStream stream, String owner, String name) throws IOException {
        byte[] bytes = stream.readNBytes(MAX_RESOURCE_BYTES + 1);
        if (bytes.length > MAX_RESOURCE_BYTES) throw problem(owner, name, "Schema exceeds export size limit", null);
        return bytes;
    }

    private void add(String owner, String name, byte[] bytes) {
        if (!name.matches("[A-Za-z0-9_$][A-Za-z0-9._$+\\-]*\\.schema\\.json"))
            throw problem(owner, name, "Unsupported schema resource name", null);
        String key = name.toLowerCase(Locale.ROOT);
        Resource previous = resources.get(key);
        if (previous != null)
            throw new SchemaProblem(owner, name, "Schema output conflicts with another owner", previous.owner(), null);
        totalBytes += bytes.length;
        if (bytes.length > MAX_RESOURCE_BYTES || totalBytes > MAX_TOTAL_BYTES)
            throw problem(owner, name, "Schema export exceeds size limit", null);
        try {
            // Strict UTF-8 decode/re-encode preserves every original byte, including whitespace and BOM.
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            JsonNode json = JSON.readTree(bytes);
            if (json == null || !json.isObject()) throw new IOException("Expected schema object");
            resources.put(key, new Resource(owner, name, text, json));
        } catch (IOException failure) { throw problem(owner, name, "Schema is not a UTF-8 JSON object", failure); }
    }

    /** Only the schema-bearing locations emitted by KlumAST 4.3.0-m.1; annotations are opaque data. */
    private void references(Resource source, JsonNode schema) {
        if (!schema.isObject()) return; // Includes boolean additionalProperties.
        for (String keyword : List.of("$id", "$anchor", "$dynamicAnchor", "$dynamicRef", "$recursiveAnchor", "$recursiveRef")) {
            if (schema.has(keyword))
                throw problem(source.owner(), source.name(), "Unsupported schema reference scope or keyword", null);
        }
        if (schema.has("$ref")) {
            try {
                // The generator emits only same-document, percent-encoded JSON pointers to one $defs entry.
                String value = schema.get("$ref").textValue();
                URI ref = URI.create(value);
                String pointer = ref.getFragment();
                if (!value.startsWith("#") || pointer == null || !pointer.startsWith("/$defs/")
                        || pointer.substring("/$defs/".length()).contains("/")
                        || !source.json().at(pointer).isObject())
                    throw new IllegalArgumentException("Expected existing same-document definition");
            } catch (RuntimeException failure) {
                throw problem(source.owner(), source.name(), "Unresolved or unsupported packaged schema reference", failure);
            }
        }
        // Map keys here are definition/property names, never keywords (a property can itself be named $ref).
        for (String keyword : List.of("$defs", "properties")) {
            JsonNode children = schema.get(keyword);
            if (children != null && children.isObject()) children.elements().forEachRemaining(child -> references(source, child));
        }
        for (String keyword : List.of("additionalProperties", "items")) {
            JsonNode child = schema.get(keyword);
            if (child != null) references(source, child);
        }
        // RawData's recursive value grammar adds anyOf to the emitted schema subset.
        for (String keyword : List.of("allOf", "anyOf")) {
            JsonNode alternatives = schema.get(keyword);
            if (alternatives != null && alternatives.isArray())
                alternatives.elements().forEachRemaining(child -> references(source, child));
        }
    }
    private static SchemaProblem problem(String owner, String name, String problem, Throwable cause) {
        return new SchemaProblem(owner, name, problem, cause);
    }
}
