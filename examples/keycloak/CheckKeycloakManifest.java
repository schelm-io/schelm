// SPDX-License-Identifier: Apache-2.0
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Helpers for the artifact qualification script, using Jackson from the packaged CLI. */
class CheckKeycloakManifest {
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final ObjectMapper JSON = new ObjectMapper();

    public static void main(String[] args) throws Exception {
        Path source = Path.of(args[1]);
        Path target = Path.of(args[2]);
        switch (args[0]) {
            case "schemas" -> extractServedSchemas(source, target);
            case "compare" -> compare(source, target, args[3]);
            default -> throw new IllegalArgumentException("Expected schemas or compare");
        }
    }

    private static void extractServedSchemas(Path source, Path directory) throws Exception {
        JsonNode spec = YAML.readTree(source.toFile()).required("spec");
        String group = spec.required("group").asText();
        // kubeconform lowercases ResourceKind in schema-location templates.
        String kind = spec.required("names").required("kind").asText().toLowerCase(Locale.ROOT);
        Files.createDirectories(directory);
        for (JsonNode version : spec.required("versions")) {
            if (version.required("served").asBoolean()) {
                String name = version.required("name").asText();
                Path schema = directory.resolve(group + "-" + kind + "-" + name + ".json");
                JSON.writeValue(schema.toFile(), version.required("schema").required("openAPIV3Schema"));
            }
        }
    }

    private static void compare(Path expected, Path actual, String environment) throws Exception {
        JsonNode expectedDocument = YAML.readTree(expected.toFile());
        JsonNode actualDocument = YAML.readTree(actual.toFile());
        JsonNode annotations = actualDocument.required("metadata").required("annotations");
        if (!annotations.required("schelm.io/deployment-id").asText().equals("acme-keycloak")
                || !annotations.required("schelm.io/managed-by").asText().equals("schelm")
                || !annotations.required("schelm.io/package-version").asText().equals("0.1.0-SNAPSHOT")
                || !annotations.required("schelm.io/package").asText().equals("keycloak")
                || !annotations.required("schelm.io/environment").asText().equals(environment))
            throw new IllegalArgumentException("Missing/incorrect Schelm resource ownership metadata");
        var metadata = (com.fasterxml.jackson.databind.node.ObjectNode) actualDocument.required("metadata");
        var remaining = ((com.fasterxml.jackson.databind.node.ObjectNode) annotations).deepCopy();
        remaining.remove(java.util.List.of("schelm.io/deployment-id", "schelm.io/managed-by",
                "schelm.io/package", "schelm.io/package-version", "schelm.io/environment"));
        if (remaining.isEmpty()) metadata.remove("annotations"); else metadata.set("annotations", remaining);
        if (!expectedDocument.equals(actualDocument)) {
            throw new IllegalArgumentException("Rendered resource differs from " + expected + ": " + actual);
        }
    }
}
