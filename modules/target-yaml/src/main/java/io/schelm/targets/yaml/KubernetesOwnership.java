// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets.yaml;

import io.schelm.postprocess.ContributionProcessor;
import io.schelm.renderexec.ContributionContent;
import io.schelm.renderexec.ContributionLedger.Origin;
import java.util.*;

/** Explicit deployment YAML policy: all application/yaml documents must be resource objects.
 * Safe parse + canonical emission preserves values, discards comments/presentation. Text is untouched.
 */
public final class KubernetesOwnership implements ContributionProcessor {
    public static final String PREFIX = "schelm.io/";
    public static final String DEPLOYMENT = PREFIX + "deployment-id";
    public static final String PACKAGE = PREFIX + "package";
    public static final String VERSION = PREFIX + "package-version";
    public static final String ENVIRONMENT = PREFIX + "environment";
    public static final String MANAGER = PREFIX + "managed-by";
    public static final String PROCESSOR_ID = "schelm.kubernetes-ownership";

    /** ID is Operations-owned and independent of Package, version, Environment and checkout path. */
    public record Context(String deploymentId, String packageId, String packageVersion, String environment) {
        public Context {
            if (deploymentId == null || !deploymentId.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,252}"))
                throw new IllegalArgumentException("deploymentId requires 1..253 ASCII identity characters (letters, digits, . _ : / -), starting alphanumeric");
            for (String value : List.of(packageId, packageVersion, environment))
                if (value.isBlank()) throw new IllegalArgumentException("Ownership information must not be blank");
        }
    }
    private final Map<String, String> annotations;
    public KubernetesOwnership(Context context) {
        var values = new LinkedHashMap<String, String>();
        values.put(DEPLOYMENT, context.deploymentId()); values.put(MANAGER, "schelm");
        values.put(PACKAGE, context.packageId()); values.put(VERSION, context.packageVersion());
        values.put(ENVIRONMENT, context.environment());
        annotations = Collections.unmodifiableMap(values);
    }
    public ContributionProcessor.Step step() { return new ContributionProcessor.Step(PROCESSOR_ID, this); }

    @Override public ContributionContent process(ContributionContent content, Origin origin) {
        if (!YamlDocuments.supportedMediaType(content.mediaType())) return content;
        var parsed = YamlDocuments.parse(content.content());
        if (parsed.isEmpty()) throw new IllegalArgumentException("Kubernetes YAML contains no resource documents");
        var documents = new ArrayList<Object>();
        for (int index = 0; index < parsed.size(); index++) {
            try {
                var resource = mapping(parsed.get(index).value(), "resource");
                nonblank(resource.get("apiVersion"), "apiVersion");
                nonblank(resource.get("kind"), "kind");
                if ("v1".equals(resource.get("apiVersion")) && "List".equals(resource.get("kind")))
                    throw new IllegalArgumentException("Core v1/List envelopes are unsupported; emit individual resources");
                var metadata = resource.containsKey("metadata") ? mapping(resource.get("metadata"), "metadata") : new LinkedHashMap<String, Object>();
                var existing = metadata.containsKey("annotations") ? mapping(metadata.get("annotations"), "metadata.annotations") : new LinkedHashMap<String, Object>();
                // Validate all reserved values before merging; never silently adopt a conflicting owner.
                for (var entry : existing.entrySet()) {
                    if (!(entry.getValue() instanceof String)) throw new IllegalArgumentException("metadata.annotations values must be strings");
                    if (entry.getKey().startsWith(PREFIX) && (!annotations.containsKey(entry.getKey())
                            || !annotations.get(entry.getKey()).equals(entry.getValue())))
                        throw new IllegalArgumentException("Reserved annotation conflict for " + (annotations.containsKey(entry.getKey())
                                ? entry.getKey() : "unsupported schelm.io/ member"));
                }
                var merged = new LinkedHashMap<String, Object>(existing);
                merged.putAll(annotations);
                var updated = new LinkedHashMap<String, Object>(metadata);
                updated.put("annotations", merged);
                var result = new LinkedHashMap<String, Object>(resource);
                result.put("metadata", updated);
                documents.add(result);
            } catch (RuntimeException failure) {
                throw new IllegalArgumentException("Cannot process Kubernetes document " + index, failure);
            }
        }
        String emitted = ManifestYaml.dumpOwnership(documents);
        List<YamlDocuments.Document> reparsed;
        try { reparsed = YamlDocuments.parse(emitted); }
        catch (YamlDocuments.InvalidYaml failure) {
            throw new IllegalArgumentException("Cannot parse emitted ownership YAML", failure);
        }
        if (documents.size() != reparsed.size())
            throw new IllegalArgumentException("Ownership YAML emission changes document count");
        for (int index = 0; index < documents.size(); index++) {
            if (!Objects.equals(documents.get(index), reparsed.get(index).value()))
                throw new IllegalArgumentException("Ownership YAML emission changes values in document " + index);
        }
        return new ContributionContent(emitted, content.mediaType());
    }
    private static void nonblank(Object value, String name) {
        if (!(value instanceof String text) || text.isBlank()) throw new IllegalArgumentException("Missing/string required: " + name);
    }
    private static Map<String, Object> mapping(Object value, String name) {
        if (!(value instanceof Map<?, ?> map) || map.keySet().stream().anyMatch(key -> !(key instanceof String)))
            throw new IllegalArgumentException(name + " must be a string-keyed mapping");
        var result = new LinkedHashMap<String, Object>();
        map.forEach((key, item) -> result.put((String) key, item));
        return result;
    }
}
