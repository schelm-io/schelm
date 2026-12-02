// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

import io.schelm.api.PackageMetadata;
import com.blackbuild.klum.ast.jackson.KlumAstModule;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.schelm.distribution.schema.*;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.events.*;
import org.yaml.snakeyaml.nodes.*;
import org.yaml.snakeyaml.representer.Representer;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CharacterCodingException;
import java.util.*;

/** Authoritative outer contract, constructed only through ScHelm's fixed trusted Schema. */
public record ProductDescriptor(PackageSchema schema) {
    public static final String PATH = "package.yaml";
    public static final String FORMAT = "1", RUNTIME = "1";
    private static final int MAX_DEPTH = 12;
    private static final ObjectMapper STRUCTURED_OUTPUT = JsonMapper.builder()
            .addModule(new KlumAstModule())
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .defaultPropertyInclusion(JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.ALWAYS))
            .build();
    private static final TypeReference<LinkedHashMap<String, Object>> STRUCTURED_TYPE = new TypeReference<>() {};

    public ProductDescriptor { Objects.requireNonNull(schema, "schema"); }

    /** Bounded data-only YAML input. No selected Package classes or executable input are consulted. */
    public static ProductDescriptor read(byte[] bytes, String source) throws IOException {
        if (bytes.length > ProductArchive.MAX_DESCRIPTOR_BYTES)
            throw new IllegalArgumentException("Excessive product descriptor size in " + source);
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            LoaderOptions options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            options.setAllowRecursiveKeys(false);
            options.setMaxAliasesForCollections(0);
            options.setNestingDepthLimit(MAX_DEPTH);
            options.setCodePointLimit(ProductArchive.MAX_DESCRIPTOR_BYTES);
            Yaml yaml = new Yaml(new SafeConstructor(options));
            int depth = 0;
            // Reject scalar aliases too (SnakeYAML's collection-alias ceiling alone does not).
            // Events are inspected before construction; there is no JVM tag constructor.
            for (Event event : yaml.parse(new StringReader(text))) {
                if (event instanceof AliasEvent || event instanceof NodeEvent node && node.getAnchor() != null)
                    throw new IllegalArgumentException("YAML anchors/aliases are unsupported");
                String tag = null;
                if (event instanceof ScalarEvent scalar) tag = scalar.getTag();
                else if (event instanceof CollectionStartEvent collection) tag = collection.getTag();
                if (tag != null && !tag.equals(Tag.STR.getValue()) && !tag.equals(Tag.BOOL.getValue()) && !tag.equals(Tag.MAP.getValue()) && !tag.equals(Tag.SEQ.getValue()))
                    throw new IllegalArgumentException("Unsupported YAML tag");
                if (event instanceof CollectionStartEvent && ++depth > MAX_DEPTH)
                    throw new IllegalArgumentException("Excessive YAML nesting");
                if (event instanceof CollectionEndEvent) depth--;
            }
            Object parsed = data(yaml.compose(new StringReader(text)));
            if (!(parsed instanceof Map<?, ?> map)) throw new IllegalArgumentException("Expected YAML mapping at product root");
            return fromStruct(map, source);
        } catch (CharacterCodingException | RuntimeException failure) {
            throw new IllegalArgumentException("Invalid product descriptor in " + source, failure);
        }
    }

    /** Exact String/Boolean data nodes: no scalar coercion, merge-key flattening or type dispatch. */
    private static Object data(Node node) {
        if (node instanceof ScalarNode scalar && Tag.STR.equals(node.getTag())) return scalar.getValue();
        if (node instanceof ScalarNode scalar && Tag.BOOL.equals(node.getTag())) {
            if (scalar.getValue().equals("true")) return true;
            if (scalar.getValue().equals("false")) return false;
            throw new IllegalArgumentException("Expected literal true or false Boolean");
        }
        if (node instanceof SequenceNode sequence && Tag.SEQ.equals(node.getTag())) {
            List<Object> values = new ArrayList<>();
            for (Node child : sequence.getValue()) values.add(data(child));
            return values;
        }
        if (node instanceof MappingNode mapping && Tag.MAP.equals(node.getTag())) {
            Map<String, Object> values = new LinkedHashMap<>();
            for (NodeTuple tuple : mapping.getValue()) {
                Object key = data(tuple.getKeyNode());
                if (!(key instanceof String name)) throw new IllegalArgumentException("Expected String YAML mapping key");
                if (values.containsKey(name)) throw new IllegalArgumentException("Duplicate YAML mapping key");
                values.put(name, data(tuple.getValueNode()));
            }
            return values;
        }
        throw new IllegalArgumentException("Expected only YAML String, Boolean, mapping or sequence nodes");
    }

    /** Small Java-callable producer/consumer seam using the ordinary fixed FromStruct factory. */
    public static ProductDescriptor fromStruct(Map<?, ?> input, String source) {
        try {
            return new ProductDescriptor(PackageSchema.Create.FromStruct(input, source));
        } catch (RuntimeException failure) {
            throw new IllegalArgumentException("Invalid product descriptor in " + source, failure);
        }
    }

    /** Fixed plain Schema keys and double-quoted String values; semantic sequence order is never sorted. */
    public byte[] yaml() {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setDefaultScalarStyle(DumperOptions.ScalarStyle.DOUBLE_QUOTED);
        options.setNonPrintableStyle(DumperOptions.NonPrintableStyle.ESCAPE);
        options.setIndicatorIndent(2);
        options.setIndentWithIndicator(true);
        options.setPrettyFlow(true);
        options.setSplitLines(false);
        options.setLineBreak(DumperOptions.LineBreak.UNIX);
        Representer representer = new Representer(options) {
            @Override protected Node representMapping(Tag tag, Map<?, ?> mapping, DumperOptions.FlowStyle style) {
                MappingNode node = (MappingNode) super.representMapping(tag, mapping, style);
                // Keep fixed Schema keys plain; dynamic input names retain quoted String identity.
                for (int index = 0; index < node.getValue().size(); index++) {
                    NodeTuple tuple = node.getValue().get(index);
                    ScalarNode key = (ScalarNode) tuple.getKeyNode();
                    if (Set.of("format", "representation", "runtime", "kind", "id", "version", "jars", "roots", "inputs",
                            "renderer", "targets", "provided", "scripts", "application", "environment", "environments",
                            "overrides", "type", "jar", "schemas", "required", "operator", "directory", "entries",
                            "helpers", "script", "bundle", "types").contains(key.getValue()))
                        node.getValue().set(index, new NodeTuple(new ScalarNode(Tag.STR, key.getValue(),
                                key.getStartMark(), key.getEndMark(), DumperOptions.ScalarStyle.PLAIN), tuple.getValueNode()));
                }
                return node;
            }
        };
        return new Yaml(representer, options).dump(toStruct()).getBytes(StandardCharsets.UTF_8);
    }

    /** Ordinary KlumAST/Jackson output of the fixed trusted Schema; no Package types are inspected. */
    public Map<String, Object> toStruct() { return STRUCTURED_OUTPUT.convertValue(schema, STRUCTURED_TYPE); }
    public String kind() { return schema.getKind() == PackageKind.APPLICATION ? "application" : "operator"; }
    public String id() { return schema.getId(); }
    public String version() { return schema.getVersion(); }
    public List<String> jars() { return schema.getJars(); }
    public Map<String, InputDeclaration> inputs() { return schema.getInputs(); }
    public List<TypeDeclaration> authoringDeclarations() {
        var declarations = new ArrayList<TypeDeclaration>();
        var roots = schema.getRoots();
        for (var root : Arrays.asList(roots.getApplication(), roots.getEnvironment(), roots.getEnvironments(), roots.getOverrides()))
            if (root != null) declarations.add(root);
        declarations.addAll(inputs().values());
        return List.copyOf(declarations);
    }
    public String applicationType() { return schema.getRoots().getApplication() == null ? null : schema.getRoots().getApplication().getType(); }
    public String environmentType() { return schema.getRoots().getEnvironment() == null ? null : schema.getRoots().getEnvironment().getType(); }
    public String environmentsType() { return schema.getRoots().getEnvironments() == null ? null : schema.getRoots().getEnvironments().getType(); }
    public String overridesType() { return schema.getRoots().getOverrides() == null ? null : schema.getRoots().getOverrides().getType(); }
    public boolean scriptRenderer() { return schema.getRenderer() != null && schema.getRenderer().getScript() != null; }
    public String scriptBundle() { return scriptRenderer() ? schema.getRenderer().getScript().getBundle() : null; }
    public String renderEntryPoint() { return schema.getRenderer() == null ? null : schema.getRenderer().getType(); }
    public String operatorId() { return schema.getProvided() == null ? null : schema.getProvided().getOperator().getId(); }
    public String operatorVersion() { return schema.getProvided() == null ? null : schema.getProvided().getOperator().getVersion(); }
    public List<String> targetTypes() { return schema.getTargets() == null ? List.of() : schema.getTargets().getTypes(); }
    public String scriptDirectory() { return schema.getScripts() == null ? null : schema.getScripts().getDirectory(); }
    public List<String> scriptEntries() { return schema.getScripts() == null ? List.of() : schema.getScripts().getEntries(); }
    public List<String> scriptHelpers() { return schema.getScripts() == null ? List.of() : schema.getScripts().getHelpers(); }
    public String roleJar(String role) {
        return switch (role) {
            case "applicationJar" -> schema.getRoots().getApplication() == null ? null : schema.getRoots().getApplication().getJar();
            case "environmentJar" -> schema.getRoots().getEnvironment() == null ? null : schema.getRoots().getEnvironment().getJar();
            case "environmentsJar" -> schema.getRoots().getEnvironments() == null ? null : schema.getRoots().getEnvironments().getJar();
            case "overridesJar" -> schema.getRoots().getOverrides() == null ? null : schema.getRoots().getOverrides().getJar();
            case "rendererJar" -> schema.getRenderer() == null ? null : schema.getRenderer().getJar();
            case "targetsJar" -> schema.getTargets() == null ? null : schema.getTargets().getJar();
            default -> throw new IllegalArgumentException("Unknown product JAR role: " + role);
        };
    }
    public PackageMetadata metadata() {
        Map<String, String> roots = new LinkedHashMap<>();
        if (applicationType() != null) roots.put("application", applicationType());
        if (environmentType() != null) roots.put("environment", environmentType());
        if (environmentsType() != null) roots.put("environments", environmentsType());
        if (overridesType() != null) roots.put("overrides", overridesType());
        return new PackageMetadata(id(), roots, version(), renderEntryPoint());
    }
    Set<String> files() {
        Set<String> files = new HashSet<>(jars()); files.add(PATH);
        for (String name : scriptEntries()) files.add(scriptDirectory() + "/" + name);
        for (String name : scriptHelpers()) files.add(scriptDirectory() + "/" + name);
        return files;
    }
}
