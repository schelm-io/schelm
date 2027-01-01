// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

import io.schelm.api.FactAssignments;
import io.schelm.artifact.Artifact;
import io.schelm.artifact.ArtifactSnapshot;
import io.schelm.distribution.schema.RootDeclaration;
import io.schelm.distribution.schema.EnvironmentDeclaration;
import io.schelm.distribution.schema.TypeDeclaration;
import io.schelm.runtime.ManagedMember;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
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

    /** Extract schemas from paired or intrinsic Operations admission. */
    public static ArtifactSnapshot extract(PackageResolver.Admission products, Map<String, byte[]> hostSchemas) {
        return extract(products, hostSchemas, false);
    }

    public static ArtifactSnapshot extract(PackageResolver.Admission products, Map<String, byte[]> hostSchemas,
                                           boolean includeOverlay) {
        var application = products.application();
        return export(application == null ? null : application.product(), products.operations().product(), hostSchemas, includeOverlay).snapshot();
    }

    /** Extract originals plus the selected release member's authoring view. */
    public static ArtifactSnapshot extractManaged(PackageResolver.Admission products, Map<String, byte[]> hostSchemas,
                                                  boolean includeOverlay, ManagedMember managed, String versionOrigin) {
        var product = products.application().product();
        var export = export(product, products.operations().product(), hostSchemas, includeOverlay);
        export.addManagedInput(product, managed, versionOrigin);
        return export.snapshot();
    }

    public static ArtifactSnapshot extractOperations(PreparedProduct operator, Map<String, byte[]> hostSchemas,
                                                     boolean includeOverlay) {
        return export(null, operator, hostSchemas, includeOverlay).snapshot();
    }

    private static PackagedSchemas export(PreparedProduct application, PreparedProduct operator,
                                          Map<String, byte[]> hostSchemas, boolean includeOverlay) {
        var export = new PackagedSchemas();
        hostSchemas.forEach((name, bytes) -> export.add("ScHelm CLI", name, bytes));
        for (String name : List.of("io.schelm.api.FactAssignments.schema.json",
                "io.schelm.api.FactAssignments.builder-body.schema.json",
                "io.schelm.api.KafkaDeploymentInput.schema.json",
                "io.schelm.api.KafkaDeploymentInput.builder-body.schema.json")) {
            export.add("ScHelm API", name, trusted(FactAssignments.class, name));
        }
        if (application != null) export.product(application, true);
        export.product(operator, false);
        if (includeOverlay) {
            var environment = operator.descriptor().schema().getRoots().getEnvironment();
            export.addOverlay(export.resource(operator, environment, environmentBody(environment)), environment);
        }
        export.resources.values().forEach(resource -> export.references(resource, resource.json()));
        return export;
    }

    private ArtifactSnapshot snapshot() {
        return new ArtifactSnapshot(resources.values().stream().map(resource ->
                new Artifact(resource.name(), "application/schema+json", resource.text(), List.of())).toList(), List.of());
    }

    /** Illustrate only top-level members from a supported generated Struct mapping. */
    public static String operationsSkeleton(PreparedProduct operator, TypeDeclaration declaration, String name) {
        var schemas = new PackagedSchemas();
        Resource resource;
        if (declaration instanceof EnvironmentDeclaration environment && name.equals(overlayName(environment))) {
            String body = environmentBody(environment);
            schemas.load(operator, environment, body);
            var original = schemas.resource(operator, environment, body);
            schemas.addOverlay(original, environment);
            resource = schemas.resources.get(name.toLowerCase(Locale.ROOT));
        } else {
            schemas.load(operator, declaration, name);
            resource = schemas.resource(operator, declaration, name);
        }
        schemas.references(resource, resource.json());
        var document = resource.json();
        var body = document;
        if (document.has("$ref") && keywordsWithin(document,
                Set.of("$schema", "$defs", "$ref", "title", "description", "x-klum-unsupported"))) {
            var ref = URI.create(document.get("$ref").textValue());
            if (ref.getRawPath().isEmpty() && ref.getFragment() != null) body = document.at(ref.getFragment());
        }
        var allowed = Set.of("$schema", "$defs", "type", "additionalProperties", "properties", "required",
                "title", "description", "x-klum-unsupported");
        if (!"object".equals(body.path("type").asText()) || !body.path("additionalProperties").isBoolean()
                || body.path("additionalProperties").booleanValue() || !body.path("properties").isObject()
                || !keywordsWithin(body, allowed))
            throw problem(resource.owner(), name, "Unsupported Operations skeleton shape", null);

        Set<String> required = new HashSet<>();
        body.path("required").forEach(member -> required.add(member.asText()));
        var text = new StringBuilder("# Operations payload schema: ").append(name)
                .append("\n# Replace {} with a mapping using the applicable fields below.\n")
                .append("# Only fields described by the generated schema are listed.\n")
                .append("# Complete and check the authored model with schelm ops validate.\n");
        var fields = new TreeMap<String, JsonNode>();
        body.path("properties").fields().forEachRemaining(field -> fields.put(field.getKey(), field.getValue()));
        for (var field : fields.entrySet()) {
            var value = field.getValue();
            String shape = switch (value.path("type").asText()) {
                case "string", "integer", "number", "boolean", "object", "array" -> value.get("type").textValue();
                default -> "";
            };
            if (value.has("additionalProperties") && value.get("additionalProperties").isObject()) shape = "map";
            if (value.has("$ref")) shape = "see schema";
            text.append("# ").append(JSON.getNodeFactory().textNode(field.getKey())).append(':');
            if (!shape.isEmpty()) text.append(' ').append(shape);
            if (required.contains(field.getKey())) text.append(" (required by schema)");
            text.append('\n');
        }
        return text.append("{}\n").toString();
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
        if (required instanceof EnvironmentDeclaration environment && !required.getSchemas().contains(environmentBody(environment)))
            throw problem(owner(product, required), environmentBody(environment), "Missing declared Environment body schema", null);
        Set<String> seen = new HashSet<>();
        for (var root : descriptor.authoringDeclarations()) {
            for (String name : root.getSchemas()) {
                if (seen.add(root.getJar() + "/" + name)) load(product, root, name);
            }
        }
    }

    /** Verify exact schema resources for runtime-selected fragment roles without loading Package types. */
    public static void verifyFragmentSchemas(PreparedProduct product) {
        var schemas = new PackagedSchemas();
        var seen = new HashSet<String>();
        for (var fragment : product.descriptor().schema().getRoots().getFragments().values()) {
            for (String name : fragment.getSchemas()) {
                if (seen.add(fragment.getJar() + "/" + name)) schemas.load(product, fragment, name);
                var resource = schemas.resource(product, fragment, name);
                schemas.references(resource, resource.json());
            }
        }
    }

    public static String environmentBody(EnvironmentDeclaration root) {
        return root.getType() + ".builder-body.schema.json";
    }

    public static String overlayName(EnvironmentDeclaration root) { return root.getType() + ".stage-overlay.schema.json"; }

    /** Check the original generated property in the owning JAR without transforming or extracting it. */
    public static String verifyManagedRoot(PreparedProduct product, String builder, boolean keyed,
                                           String name, String declaration) {
        var root = product.descriptor().schema().getRoots().getApplication();
        var schemas = new PackagedSchemas();
        String resourceName = root.getType() + ".schema.json";
        schemas.verifyManagedProperty(product, root, resourceName, builder, name, declaration);
        String body = root.getType() + ".builder-body.schema.json";
        if (root.getSchemas().contains(body))
            schemas.verifyManagedProperty(product, root, body, keyed ? builder + "::keyless" : builder, name, declaration);
        return resourceName;
    }

    private void verifyManagedProperty(PreparedProduct product, RootDeclaration root, String file, String builder,
                                       String name, String declaration) {
        load(product, root, file);
        Resource original = resource(product, root, file);
        JsonNode document = original.json();
        references(original, document);
        String reference = document.path("$ref").asText();
        String fragment = URI.create(reference).getFragment();
        if (!reference.startsWith("#") || !("/$defs/" + builder).equals(fragment))
            throw problem(original.owner(), file, "Original generated schema does not select the admitted Application Builder", null);
        managedObject(original, name, declaration);
    }

    public static String authoredInputName(String applicationType) { return applicationType + ".authored-input.schema.json"; }

    private void addManagedInput(PreparedProduct application, ManagedMember managed, String versionOrigin) {
        var root = application.descriptor().schema().getRoots().getApplication();
        String rootName = root.getType() + ".schema.json";
        String service = managed.serviceSchemaResource();
        var owner = owner(application, root);
        if (service == null)
            throw problem(owner, rootName, "Managed Application authoring requires a declared keyless body schema", null);
        if (!rootName.equals(managed.schemaResource())
                || !(rootName.equals(service) || (root.getType() + ".builder-body.schema.json").equals(service))
                || !root.getSchemas().contains(service) || !managed.rootNames().contains(managed.schemaProperty()))
            throw problem(owner, rootName, "Managed authoring contract disagrees with the declared Application schema", null);

        var source = resource(application, root, service);
        String name = managed.schemaProperty();
        var object = managedObject(source, name, ManagedMember.DECLARATION).deepCopy();
        var properties = (ObjectNode) object.get("properties");
        properties.remove(name);
        for (String reserved : managed.rootNames()) {
            if (properties.has(reserved))
                throw problem(owner, service, "Application schema exposes another property for reserved root name " + reserved, null);
        }
        var required = (ArrayNode) object.get("required");
        for (int i = 0; i < required.size(); i++) {
            if (name.equals(required.get(i).textValue())) {
                required.remove(i);
                break;
            }
        }
        var view = (ObjectNode) source.json().deepCopy();
        var definitions = (ObjectNode) view.get("$defs");
        String definition = "ScHelmManagedApplicationInput";
        if (definitions.has(definition))
            throw problem(owner, service, "Managed authoring definition conflicts with an original definition", null);
        definitions.set(definition, object);
        view.put("$ref", "#/$defs/" + definition);
        String description = view.path("description").asText("");
        view.put("description", (description.isEmpty() ? "" : description + "\n\n")
                + versionOrigin + " supplies the Application root version. Edit the release selection file to change it. "
                + "Independent nested versions are authored here.");
        String file = authoredInputName(root.getType());
        add(owner, file, view.toPrettyString().getBytes(StandardCharsets.UTF_8));
        var derived = resource(application, root, file);
        references(derived, derived.json());
    }

    private static ObjectNode managedObject(Resource original, String name, String declaration) {
        var document = original.json();
        String fragment = URI.create(document.path("$ref").asText()).getFragment();
        JsonNode object = fragment == null ? JSON.missingNode() : document.at(fragment);
        JsonNode property = object.path("properties").path(name);
        if (!keywordsWithin(document, Set.of("$schema", "$defs", "$ref", "description", "x-klum-unsupported"))
                || !"https://json-schema.org/draft/2020-12/schema".equals(document.path("$schema").asText())
                || !document.path("$defs").isObject() || !object.isObject()
                || !keywordsWithin(object, Set.of("type", "properties", "required", "additionalProperties"))
                || !"object".equals(object.path("type").asText())
                || !object.path("additionalProperties").isBoolean() || object.path("additionalProperties").booleanValue()
                || !object.path("properties").isObject() || !object.path("required").isArray()
                || !"string".equals(property.path("type").asText())
                || !declaration.equals(property.path("x-klum-constraint-source").asText()))
            throw problem(original.owner(), original.name(),
                    "Original generated schema does not expose the admitted managed property " + name
                    + " in a supported closed Application root shape", null);
        var names = new HashSet<String>();
        for (JsonNode member : object.get("required")) {
            if (!member.isTextual() || !object.get("properties").has(member.textValue()) || !names.add(member.textValue()))
                throw problem(original.owner(), original.name(), "Invalid required properties in the managed Application root", null);
        }
        if (!names.contains(name))
            throw problem(original.owner(), original.name(), "Original generated schema does not require the admitted managed property " + name, null);
        return (ObjectNode) object;
    }

    /** The projected property shapes are also used to admit runtime overlay commands. */
    public static Map<String, Boolean> overlayMembers(PreparedProduct product, EnvironmentDeclaration root) {
        var schemas = new PackagedSchemas();
        String body = environmentBody(root);
        schemas.load(product, root, body);
        return schemas.addOverlay(schemas.resource(product, root, body), root);
    }

    private Map<String, Boolean> addOverlay(Resource source, EnvironmentDeclaration root) {
        references(source, source.json());
        JsonNode full = source.json();
        if (full.has("$ref")) {
            if (!keywordsWithin(full, Set.of("$schema", "$defs", "$ref", "title", "description", "x-klum-unsupported")))
                throw problem(source.owner(), source.name(), "Unsupported generated overlay root shape", null);
            full = full.at(URI.create(full.get("$ref").textValue()).getFragment());
        }
        if (!"object".equals(full.path("type").asText()) || !full.path("additionalProperties").isBoolean()
                || full.path("additionalProperties").booleanValue() || !full.path("properties").isObject()
                || !keywordsWithin(full, Set.of("$schema", "$defs", "type", "additionalProperties", "properties", "required", "title", "description", "x-klum-unsupported")))
            throw problem(source.owner(), source.name(), "Unsupported generated overlay root shape", null);
        var members = new LinkedHashMap<String, Boolean>();
        ObjectNode partial = JSON.createObjectNode();
        partial.put("$schema", source.json().path("$schema").asText("https://json-schema.org/draft/2020-12/schema"));
        partial.put("type", "object");
        partial.put("additionalProperties", false);
        var properties = partial.putObject("properties");
        if (source.json().has("$defs")) partial.set("$defs", source.json().get("$defs"));
        for (String member : root.getStageOverrideMembers()) {
            JsonNode property = full.path("properties").path(member);
            boolean child = property.has("$ref");
            if (Set.of("externalFacts", "facts", "factInventory", "inventory", "factAssignments", "assignments").contains(member)
                    || (child ? !isOwnedObject(source.json(), property)
                              : !Set.of("string", "integer", "number", "boolean").contains(property.path("type").asText())))
                throw problem(source.owner(), source.name(), "Unsupported stage override member " + member, null);
            members.put(member, child);
            properties.set(member, property);
        }
        if (members.isEmpty() || members.values().stream().filter(Boolean::booleanValue).count() > 1)
            throw problem(source.owner(), source.name(), "Stage overlay requires declared members and supports at most one owned child", null);
        add(source.owner(), overlayName(root), partial.toPrettyString().getBytes(StandardCharsets.UTF_8));
        return Collections.unmodifiableMap(members);
    }

    private static boolean isOwnedObject(JsonNode document, JsonNode property) {
        return keywordsWithin(property, Set.of("$ref", "title", "description", "deprecated", "examples"))
                && "object".equals(document.at(URI.create(property.get("$ref").textValue()).getFragment()).path("type").asText());
    }

    private static boolean keywordsWithin(JsonNode schema, Set<String> supported) {
        var names = schema.fieldNames();
        while (names.hasNext()) if (!supported.contains(names.next())) return false;
        return true;
    }

    private void load(PreparedProduct product, TypeDeclaration declaration, String name) {
        String owner = owner(product, declaration);
        if (!declaration.getSchemas().contains(name))
            throw problem(owner, name, "Schema resource is not declared for the selected root", null);
        try (JarFile jar = new JarFile(product.directory().resolve(declaration.getJar()).toFile())) {
            var entry = jar.getJarEntry(PREFIX + name);
            if (entry == null || entry.isDirectory()) throw problem(owner, name, "Missing declared schema in its owning JAR", null);
            try (InputStream stream = jar.getInputStream(entry)) { add(owner, name, read(stream, owner, name)); }
        } catch (IOException failure) { throw problem(owner, name, "Cannot read declared schema", failure); }
    }

    private Resource resource(PreparedProduct product, TypeDeclaration declaration, String name) {
        String owner = owner(product, declaration);
        var resource = resources.get(name.toLowerCase(Locale.ROOT));
        if (resource == null || !resource.owner().equals(owner) || !resource.name().equals(name))
            throw problem(owner, name, "Missing declared schema in its owning JAR", null);
        return resource;
    }

    private static String owner(PreparedProduct product, TypeDeclaration declaration) {
        var descriptor = product.descriptor();
        return descriptor.kind() + " Package " + descriptor.id() + ":" + descriptor.version() + " / " + declaration.getJar();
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

    /** Only the schema-bearing locations emitted by KlumAST 4.3.0-m.3; annotations are opaque data. */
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
