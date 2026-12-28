// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import groovy.json.JsonOutput;
import groovy.json.JsonSlurper;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipFile;
import org.gradle.work.DisableCachingByDefault;

/** Data-only Gradle adapter. Descriptor syntax/semantics are checked by PackageDescriptorWriter. */
@DisableCachingByDefault(because = "Adapter-local resolution evidence includes absolute original-input paths")
public abstract class WritePackageInputs extends DefaultTask {
    @Input public abstract MapProperty<String, Object> getDescriptor();
    @Input public abstract Property<String> getPackageVersion();
    @Input public abstract Property<String> getResolutionEvidence();
    @Input public abstract MapProperty<String, List<String>> getOwnerPaths();
    @Input public abstract MapProperty<String, List<String>> getRequiredContracts();
    @Input public abstract MapProperty<String, List<String>> getOfferedContracts();
    @InputFiles @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getComponentFiles();
    @InputFile @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getTargetDeclarations();
    @OutputFile public abstract RegularFileProperty getDescriptorInput();
    @OutputFile public abstract RegularFileProperty getEvidenceFile();

    @SuppressWarnings("unchecked")
    @TaskAction public void write() throws Exception {
        Map<String, Object> evidence = (Map<String, Object>) new JsonSlurper().parseText(getResolutionEvidence().get());
        Map<String, Object> descriptor = (Map<String, Object>) new JsonSlurper().parseText(JsonOutput.toJson(getDescriptor().get()));
        for (String reserved : List.of("format", "representation", "runtime", "version", "jars", "targets", "requiresContracts", "providesContracts"))
            if (descriptor.containsKey(reserved)) throw new GradleException("Descriptor field '" + reserved + "' is supplied by the plugin");
        descriptor.putAll(Map.of("format", "2", "representation", "compiled", "runtime", "2", "version", getPackageVersion().get()));
        List<Map<String, Object>> artifacts = (List<Map<String, Object>>) evidence.get("artifacts");
        Map<String, File> selected = new TreeMap<>();
        for (var artifact : artifacts) if (artifact.get("location") != null)
            selected.put((String) artifact.get("location"), new File((String) artifact.get("file")));
        descriptor.put("jars", new ArrayList<>(selected.keySet()));
        Map<String, Object> requires = new TreeMap<>(), provides = new TreeMap<>();
        for (var entry : getRequiredContracts().get().entrySet()) {
            var fields = entry.getValue();
            File artifact = new File(fields.get(1));
            checkContractAnchors(artifact, fields.subList(2, fields.size()));
            String digest = HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(Files.readAllBytes(artifact.toPath())));
            requires.put(entry.getKey(), Map.of("artifact", fields.getFirst(), "sha256", digest, "types", fields.subList(2, fields.size())));
        }
        for (var entry : getOfferedContracts().get().entrySet()) {
            var fields = entry.getValue();
            File artifact = new File(fields.get(1));
            String member = "lib/" + artifact.getName();
            if (!artifact.equals(selected.get(member)))
                throw new GradleException("Contract offer must identify a selected bundled original JAR: " + entry.getKey());
            checkContractAnchors(artifact, fields.subList(2, fields.size()));
            provides.put(entry.getKey(), Map.of("artifact", fields.getFirst(), "jar", member, "types", fields.subList(2, fields.size())));
        }
        if (!requires.isEmpty()) descriptor.put("requiresContracts", requires);
        if (!provides.isEmpty()) descriptor.put("providesContracts", provides);
        var targets = (List<?>) new JsonSlurper().parse(getTargetDeclarations().get().getAsFile());
        if (!targets.isEmpty()) descriptor.put("targets", targets);
        for (var owner : getOwnerPaths().get().entrySet()) {
            if (owner.getValue().isEmpty()) continue;
            File file = new File(owner.getValue().getFirst());
            String member = "lib/" + file.getName();
            if (owner.getValue().size() != 1 || !file.equals(selected.get(member)))
                throw new GradleException(owner.getKey() + " must identify exactly one selected bundled JAR");
            Object role = descriptor;
            for (String field : owner.getKey().split("\\.")) role = role instanceof Map<?, ?> map ? map.get(field) : null;
            if (!(role instanceof Map<?, ?>)) throw new GradleException(owner.getKey() + " needs a typed role declaration");
            Map<String, Object> declaration = (Map<String, Object>) role;
            if (declaration.containsKey("jar")) throw new GradleException("Declare " + owner.getKey() + " ownership through its Owner configuration");
            declaration.put("jar", member);
            // Exact producer root names select only their generated resources in the finished owner JAR.
            // No classloading, arbitrary private-resource discovery or consumer-side inference.
            if (owner.getKey().startsWith("roots.") && !declaration.containsKey("schemas")) {
                List<String> schemas = new ArrayList<>();
                try (ZipFile jar = new ZipFile(file)) {
                    for (String suffix : List.of(".schema.json", ".builder-body.schema.json")) {
                        String name = declaration.get("type") + suffix;
                        if (jar.getEntry("META-INF/schelm/json-schema/" + name) != null) schemas.add(name);
                    }
                }
                if (!schemas.isEmpty()) declaration.put("schemas", schemas);
            }
        }
        // Checkout input declarations use explicit existing lib members, without another Package role/configuration.
        Object inputDeclarations = descriptor.get("inputs");
        if (inputDeclarations instanceof Map<?, ?> declarations) for (var entry : declarations.entrySet()) {
            if (!(entry.getValue() instanceof Map<?, ?>)) throw new GradleException("inputs needs typed declarations");
            Map<String, Object> declaration = (Map<String, Object>) entry.getValue();
            File owner = selected.get(declaration.get("jar"));
            if (owner == null) throw new GradleException("inputs." + entry.getKey() + ".jar must identify a selected bundled JAR");
            if (!declaration.containsKey("schemas")) {
                List<String> schemas = new ArrayList<>();
                try (ZipFile jar = new ZipFile(owner)) {
                    String name = declaration.get("type") + ".schema.json";
                    if (jar.getEntry("META-INF/schelm/json-schema/" + name) != null) schemas.add(name);
                }
                declaration.put("schemas", schemas);
            }
        }
        write(getDescriptorInput().get().getAsFile(), JsonOutput.toJson(descriptor));
        write(getEvidenceFile().get().getAsFile(), JsonOutput.toJson(evidence));
    }

    private static void checkContractAnchors(File artifact, List<String> types) throws java.io.IOException {
        try (ZipFile jar = new ZipFile(artifact)) {
            for (String type : types) {
                var member = jar.getEntry(type.replace('.', '/') + ".class");
                if (member == null || member.isDirectory())
                    throw new GradleException("Missing contract anchor " + type + " in " + artifact.getName());
            }
        }
    }

    private static void write(File file, String json) throws Exception {
        Files.createDirectories(file.toPath().getParent());
        Files.writeString(file.toPath(), JsonOutput.prettyPrint(json) + "\n", StandardCharsets.UTF_8);
    }
}
