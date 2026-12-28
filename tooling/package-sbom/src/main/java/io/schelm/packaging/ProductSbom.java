// SPDX-License-Identifier: Apache-2.0
package io.schelm.packaging;

import io.schelm.distribution.ProductDescriptor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import org.cyclonedx.Version;
import org.cyclonedx.generators.json.BomJsonGenerator;
import org.cyclonedx.model.*;
import org.cyclonedx.model.component.evidence.Occurrence;
import org.cyclonedx.parsers.JsonParser;
import org.w3c.dom.Element;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipFile;

/** Producer-only standard BOM generation. No Model execution or consumer dependency resolution. */
public final class ProductSbom {
    public static final String PATH = "metadata/sbom.cdx.json";
    private static final String SUBJECT = "schelm-package";

    /** Resolver/publication identity, never inferred from a filename. PURL may be absent. */
    public record Identity(String group, String name, String version, String purl) {}
    /** location/file describe selected bundled bytes; external requirements have neither. */
    public record Artifact(String ref, String location, String file, Identity identity, String pom, List<String> suppliedBy) {}
    public record Edge(String ref, List<String> dependsOn) {}
    /** Build-tool-neutral producer evidence, not a Package/consumer descriptor. */
    public record Evidence(Identity subject, List<Artifact> artifacts, List<Edge> dependencies, List<String> roots) {}

    private ProductSbom() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 4 && args.length != 5)
            throw new IllegalArgumentException("Expected generate descriptor evidence output [render-directory]");
        if (!args[0].equals("generate")) throw new IllegalArgumentException("Unknown producer operation");
        ProductDescriptor descriptor = ProductDescriptor.read(Files.readAllBytes(Path.of(args[1])), args[1]);
        Evidence evidence = readEvidence(Path.of(args[2]));
        byte[] bytes = generate(descriptor, evidence, args.length == 5 ? Path.of(args[4]) : null);
        Path output = Path.of(args[3]);
        Files.createDirectories(output.toAbsolutePath().getParent());
        Files.write(output, bytes);
    }

    public static Evidence readEvidence(Path path) throws IOException {
        return new ObjectMapper().readValue(path.toFile(), Evidence.class);
    }

    public static byte[] generate(ProductDescriptor descriptor, Evidence evidence, Path renderDirectory) throws Exception {
        Component subject = component(SUBJECT, Component.Type.APPLICATION, descriptor.id(), false);
        subject.setVersion(descriptor.version());
        if (evidence.subject() != null) {
            subject.setGroup(evidence.subject().group());
            subject.setPurl(evidence.subject().purl());
        }
        subject.setDescription("Completed ScHelm " + descriptor.kind() + " Package");
        Metadata metadata = new Metadata();
        metadata.setTimestamp(null); // The library constructor otherwise supplies wall-clock time.
        metadata.setComponent(subject);
        Bom bom = new Bom();
        bom.setMetadata(metadata); // Optional serial number deliberately absent; BOM version is 1.
        Map<String, Component> components = new TreeMap<>();
        Set<String> locations = new HashSet<>();
        for (Artifact artifact : evidence.artifacts()) {
            require(!SUBJECT.equals(artifact.ref()), "Reserved artifact reference");
            boolean external = artifact.location() == null;
            require(external == (artifact.file() == null), "Artifact needs both location and source file");
            Component c = component(artifact.ref(), Component.Type.LIBRARY,
                    artifact.identity() == null ? Path.of(artifact.location()).getFileName().toString() : artifact.identity().name(), external);
            if (artifact.identity() != null) {
                c.setGroup(artifact.identity().group()); c.setVersion(artifact.identity().version());
                c.setPurl(artifact.identity().purl());
            }
            if (external) {
                require(artifact.suppliedBy() != null && !artifact.suppliedBy().isEmpty(), "External requirement has no provider");
                c.setDescription("Required from " + String.join(", ", new TreeSet<>(artifact.suppliedBy())) + "; not bundled or deployment-pinned");
                if (artifact.suppliedBy().contains("shared contract")) {
                    var digests = descriptor.requiresContracts().values().stream()
                            .filter(requirement -> requirement.getArtifact().equals(coordinate(c)))
                            .map(requirement -> requirement.getSha256()).distinct().toList();
                    require(digests.size() == 1, "Missing or inconsistent exact shared contract digest for " + coordinate(c));
                    c.setHashes(List.of(new Hash(Hash.Algorithm.SHA_256, digests.getFirst())));
                }
            } else {
                require(locations.add(artifact.location()), "Duplicate bundled location");
                require(artifact.suppliedBy() == null || artifact.suppliedBy().isEmpty(), "Bundled artifact also provided");
                content(c, artifact.location(), Files.readAllBytes(Path.of(artifact.file())));
            }
            if (artifact.pom() != null) publication(c, Path.of(artifact.pom()));
            require(components.putIfAbsent(c.getBomRef(), c) == null, "Duplicate artifact reference");
        }
        require(locations.equals(new HashSet<>(descriptor.jars())), "Evidence differs from selected descriptor JARs");
        List<String> roots = new ArrayList<>(evidence.roots());
        for (List<String> names : List.of(descriptor.scriptEntries(), descriptor.scriptHelpers())) {
            for (String name : names) {
                require(renderDirectory != null, "Executable text requires its source directory");
                String location = descriptor.scriptDirectory() + "/" + name;
                Component file = component(location, Component.Type.FILE, name, false);
                content(file, location, Files.readAllBytes(renderDirectory.resolve(name)));
                require(components.putIfAbsent(location, file) == null, "Duplicate executable reference");
                roots.add(location);
            }
        }
        Map<String, Set<String>> graph = new TreeMap<>();
        for (Edge edge : evidence.dependencies()) {
            require(components.containsKey(edge.ref()), "Unknown dependency parent " + edge.ref());
            graph.computeIfAbsent(edge.ref(), ignored -> new TreeSet<>()).addAll(edge.dependsOn());
        }
        graph.put(SUBJECT, new TreeSet<>(roots));
        for (var entry : graph.entrySet()) for (String ref : entry.getValue())
            require(components.containsKey(ref), "Unknown dependency child " + ref);
        bom.setComponents(new ArrayList<>(components.values()));
        bom.setDependencies(graph.entrySet().stream().map(entry -> {
            Dependency dependency = new Dependency(entry.getKey());
            dependency.setDependencies(entry.getValue().stream().map(Dependency::new).toList());
            return dependency;
        }).toList());
        verifyContracts(descriptor, bom);
        byte[] bytes = new BomJsonGenerator(bom, Version.VERSION_17).toJsonBytes(false);
        validate(bytes);
        return bytes;
    }

    /** Called by producer assembly verification after the common ProductArchive preflight. */
    public static void verify(Path archive, Evidence evidence, Path renderDirectory) throws Exception {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            ProductDescriptor descriptor = ProductDescriptor.read(member(zip, ProductDescriptor.PATH), archive.toString());
            byte[] bytes = member(zip, PATH);
            validate(bytes);
            Bom bom = new JsonParser().parse(bytes);
            verifyInventory(zip, bom);
            verifyContracts(descriptor, bom);
            // Fresh original inputs and resolver evidence qualify identity, graph and canonical bytes.
            require(Arrays.equals(bytes, generate(descriptor, evidence, renderDirectory)), "BOM differs from producer evidence/original inputs");
        }
    }

    /**
     * Finished BOM checks need no original build paths or dependency resolver.
     * Caller first applies ProductArchive.validate to this same private finished snapshot.
     * Retained producer identity/graph evidence is checked for consistency, not independently authenticated.
     */
    public static void verifyFinished(Path archive) throws Exception {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            ProductDescriptor descriptor = ProductDescriptor.read(member(zip, ProductDescriptor.PATH), archive.toString());
            JsonNode document = document(member(zip, PATH));
            verifySubject(document, descriptor);
            Bom bom = new JsonParser().parse(member(zip, PATH));
            verifyInventory(zip, bom);
            Set<String> refs = new HashSet<>(); refs.add(SUBJECT);
            for (Component component : bom.getComponents()) {
                require(component.getBomRef() != null && !component.getBomRef().isBlank() && refs.add(component.getBomRef()),
                        "Missing or duplicate BOM reference");
                require(component.getComponents() == null || component.getComponents().isEmpty(), "Nested promotion BOM components are unsupported");
            }
            Set<String> parents = new HashSet<>();
            for (Dependency dependency : bom.getDependencies()) {
                require(refs.contains(dependency.getRef()) && parents.add(dependency.getRef()), "Invalid BOM dependency parent");
                if (dependency.getDependencies() != null) for (Dependency child : dependency.getDependencies())
                    require(refs.contains(child.getRef()), "Unknown BOM dependency child");
            }
            require(parents.contains(SUBJECT), "Missing Package dependency evidence");
            verifyContracts(descriptor, bom);
        }
    }

    private static String coordinate(Component component) {
        return component.getGroup() + ":" + component.getName() + ":" + component.getVersion();
    }

    private static void verifyContracts(ProductDescriptor descriptor, Bom bom) {
        Set<String> required = new HashSet<>();
        descriptor.requiresContracts().forEach((id, contract) -> {
            var matches = bom.getComponents().stream().filter(component -> Boolean.TRUE.equals(component.getIsExternal())
                    && coordinate(component).equals(contract.getArtifact())).toList();
            require(matches.size() == 1, "Expected one external BOM component for shared contract " + id);
            var component = matches.getFirst();
            require(component.getType() == Component.Type.LIBRARY && component.getHashes() != null
                    && component.getHashes().size() == 1 && component.getHashes().getFirst().getAlgorithm().equals("SHA-256")
                    && component.getHashes().getFirst().getValue().equals(contract.getSha256()),
                    "BOM differs from compiled-against shared contract " + id);
            required.add(component.getBomRef());
        });
        for (var component : bom.getComponents()) if (Boolean.TRUE.equals(component.getIsExternal())
                && component.getHashes() != null && !component.getHashes().isEmpty())
            require(required.contains(component.getBomRef()), "Unexpected external hash in BOM: " + component.getBomRef());
        Set<String> children = new HashSet<>();
        for (var edge : bom.getDependencies()) if (edge.getDependencies() != null)
            for (var child : edge.getDependencies()) children.add(child.getRef());
        require(children.containsAll(required), "BOM graph omits shared contract dependencies");
        descriptor.providesContracts().forEach((id, offer) -> {
            var matches = bom.getComponents().stream().filter(component -> coordinate(component).equals(offer.getArtifact())
                    && !Boolean.TRUE.equals(component.getIsExternal()) && component.getEvidence() != null
                    && component.getEvidence().getOccurrences().stream().anyMatch(found -> offer.getJar().equals(found.getLocation()))).toList();
            require(matches.size() == 1 && matches.getFirst().getType() == Component.Type.LIBRARY,
                    "BOM differs from bundled shared contract " + id);
        });
    }

    /** Preserve the complete standard document as data; only the declared Subject fields can change. */
    static byte[] promote(Path archive, ProductDescriptor original, ProductDescriptor target) throws Exception {
        verifyFinished(archive);
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            JsonNode document = document(member(zip, PATH));
            ObjectNode subject = (ObjectNode) document.path("metadata").path("component");
            if (subject.has("purl")) subject.put("purl", promotedPurl(subject.path("purl").asText(), original.version(), target.version()));
            subject.put("version", target.version());
            byte[] bytes = new ObjectMapper().writeValueAsBytes(document);
            validate(bytes); verifySubject(document, target);
            return bytes;
        }
    }

    private static JsonNode document(byte[] bytes) throws Exception {
        ObjectMapper mapper = new ObjectMapper(JsonFactory.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(64).build()).build());
        JsonNode document;
        try {
            document = mapper.enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(bytes);
            validate(bytes);
        } catch (IOException failure) {
            // These bytes are already in memory: parsing failure is BOM data, not destination/workspace I/O.
            throw new IllegalArgumentException("Cannot interpret Package BOM document", failure);
        }
        // Initial promotion supports the standard envelope emitted by the current producers.
        // Reject additional identity-bearing metadata rather than silently leave it stale.
        only(document, Set.of("bomFormat", "specVersion", "version", "metadata", "components", "dependencies"));
        only(document.path("metadata"), Set.of("component"));
        only(document.path("metadata").path("component"), Set.of("bom-ref", "type", "scope", "isExternal", "group", "name", "version", "purl", "description"));
        require(document.path("components").isArray() && document.path("dependencies").isArray(), "Missing BOM component/graph evidence");
        for (JsonNode dependency : document.path("dependencies")) only(dependency, Set.of("ref", "dependsOn"));
        return document;
    }
    private static void only(JsonNode object, Set<String> admitted) {
        require(object.isObject(), "Unsupported BOM envelope");
        object.fieldNames().forEachRemaining(name -> require(admitted.contains(name), "Unsupported promotion BOM metadata field: " + name));
    }
    private static void verifySubject(JsonNode document, ProductDescriptor descriptor) {
        JsonNode subject = document.path("metadata").path("component");
        require(SUBJECT.equals(subject.path("bom-ref").asText()) && "application".equals(subject.path("type").asText())
                && "required".equals(subject.path("scope").asText()) && subject.path("isExternal").isBoolean() && !subject.path("isExternal").asBoolean()
                && descriptor.id().equals(subject.path("name").asText()) && descriptor.version().equals(subject.path("version").asText())
                && ("Completed ScHelm " + descriptor.kind() + " Package").equals(subject.path("description").asText()),
                "BOM Subject differs from Package descriptor");
        if (subject.has("purl")) promotedPurl(subject.path("purl").asText(), descriptor.version(), descriptor.version());
    }
    private static String promotedPurl(String purl, String from, String to) {
        // Current producer Subject PURLs are Maven ZIP coordinates; versions here use the bounded ASCII transition grammar.
        var match = java.util.regex.Pattern.compile("(pkg:maven/[^/@?#]+/[^/@?#]+)@([^@?#]+)(\\?type=zip)").matcher(purl);
        require(match.matches() && match.group(2).equals(from), "Unsupported or stale Package Subject PURL");
        return match.group(1) + "@" + to + match.group(3);
    }
    private static void verifyInventory(ZipFile zip, Bom bom) throws Exception {
        Set<String> reported = new HashSet<>();
        for (Component component : bom.getComponents()) {
            if (Boolean.TRUE.equals(component.getIsExternal())) {
                require(component.getEvidence() == null,
                        "External requirement claims bundled bytes");
                require(component.getScope() == Component.Scope.REQUIRED, "Provided component is not required");
                continue;
            }
            require(component.getEvidence() != null && component.getEvidence().getOccurrences().size() == 1,
                    "Bundled component needs one exact archive location");
            String location = component.getEvidence().getOccurrences().getFirst().getLocation();
            require(reported.add(location), "Duplicate BOM location");
            require(component.getHashes().size() == 1 && component.getHashes().getFirst().getAlgorithm().equals("SHA-256"),
                    "Bundled component needs exact SHA-256");
            require(component.getHashes().getFirst().getValue().equals(sha256(member(zip, location))), "BOM hash differs: " + location);
        }
        Set<String> actual = new HashSet<>();
        for (var entries = zip.entries(); entries.hasMoreElements();) {
            var entry = entries.nextElement();
            if (!entry.isDirectory() && (entry.getName().startsWith("lib/") || entry.getName().startsWith("render/")))
                actual.add(entry.getName());
        }
        require(reported.equals(actual), "BOM differs from actual bundled JAR/executable membership");
    }


    public static void validate(byte[] bytes) throws IOException {
        var errors = new JsonParser().validate(bytes, Version.VERSION_17);
        require(errors.isEmpty(), "Invalid CycloneDX 1.7 document: " + errors);
    }

    private static Component component(String ref, Component.Type type, String name, boolean external) {
        Component c = new Component(); c.setBomRef(ref); c.setType(type); c.setName(name);
        c.setScope(Component.Scope.REQUIRED); c.setIsExternal(external); return c;
    }
    private static void content(Component c, String location, byte[] bytes) throws Exception {
        c.setHashes(List.of(new Hash(Hash.Algorithm.SHA_256, sha256(bytes))));
        Occurrence occurrence = new Occurrence(); occurrence.setLocation(location);
        org.cyclonedx.model.Evidence found = new org.cyclonedx.model.Evidence();
        found.setOccurrences(List.of(occurrence)); c.setEvidence(found);
    }
    private static byte[] member(ZipFile zip, String name) throws IOException {
        var entry = zip.getEntry(name);
        require(entry != null, "Missing archive member " + name);
        try (var input = zip.getInputStream(entry)) { return input.readAllBytes(); }
    }
    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }

    /** Only directly declared POM metadata; never resolves parents or copies repository credentials. */
    private static void publication(Component component, Path pom) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        Element root;
        try (var stream = Files.newInputStream(pom)) { root = factory.newDocumentBuilder().parse(stream).getDocumentElement(); }
        List<ExternalReference> references = new ArrayList<>();
        reference(references, ExternalReference.Type.WEBSITE, text(root, "url"));
        Element scm = child(root, "scm");
        if (scm != null) reference(references, ExternalReference.Type.VCS, text(scm, "url"));
        LicenseChoice licenses = new LicenseChoice();
        Element declared = child(root, "licenses");
        if (declared != null) for (var node = declared.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element element) || !element.getTagName().equals("license")) continue;
            String name = text(element, "name"), url = safeUrl(text(element, "url"));
            reference(references, ExternalReference.Type.LICENSE, url);
            if (name == null) continue;
            License license = new License(); license.setName(name); license.setUrl(url); licenses.addLicense(license);
        }
        if (licenses.getItems() != null) component.setLicenses(licenses);
        if (!references.isEmpty()) component.setExternalReferences(references);
    }
    private static void reference(List<ExternalReference> references, ExternalReference.Type type, String value) {
        String url = safeUrl(value);
        if (url == null) return;
        ExternalReference reference = new ExternalReference(); reference.setType(type); reference.setUrl(url);
        references.add(reference);
    }
    private static String safeUrl(String value) {
        if (value == null || value.contains("${")) return null;
        try {
            URI uri = URI.create(value);
            return uri.getScheme() != null && Set.of("https", "http").contains(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null ? uri.toASCIIString() : null;
        } catch (IllegalArgumentException invalid) { return null; }
    }
    private static Element child(Element element, String name) {
        for (var node = element.getFirstChild(); node != null; node = node.getNextSibling())
            if (node instanceof Element child && child.getTagName().equals(name)) return child;
        return null;
    }
    private static String text(Element element, String name) {
        Element child = child(element, name);
        if (child == null) return null;
        String value = child.getTextContent().trim();
        return value.isEmpty() || value.contains("${") ? null : value;
    }
}
