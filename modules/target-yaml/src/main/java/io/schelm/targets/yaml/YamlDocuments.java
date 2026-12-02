// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets.yaml;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.events.AliasEvent;
import org.yaml.snakeyaml.events.CollectionStartEvent;
import org.yaml.snakeyaml.events.DocumentStartEvent;
import org.yaml.snakeyaml.events.ScalarEvent;
import org.yaml.snakeyaml.nodes.Tag;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Bounded YAML adapter, not a general schema validator. Never emits/reserializes input. */
final class YamlDocuments {
    private static final Set<String> SAFE_TAGS = Set.of("null", "bool", "int", "float",
            "omap", "set", "str", "seq", "map", "merge");
    record Document(Object value, int offset, boolean explicitStart) {}
    static final class InvalidYaml extends IllegalArgumentException {
        final int documentPosition;
        final boolean unsupported;
        InvalidYaml(int documentPosition, RuntimeException cause) {
            super("Cannot parse YAML document " + documentPosition, cause);
            this.documentPosition = documentPosition;
            this.unsupported = cause instanceof UnsupportedPolicy;
        }
    }
    private static final class UnsupportedPolicy extends IllegalArgumentException {
        UnsupportedPolicy(String message) { super(message); }
    }
    private static Yaml parser() {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        return new Yaml(new SafeConstructor(options) {
            {
                // Kubernetes' YAML-to-JSON path (go-yaml v2) keeps date/timestamp
                // scalars as lexical strings when decoding untyped maps.
                yamlConstructors.put(Tag.TIMESTAMP, new ConstructYamlStr());
            }
        });
    }
    static List<Document> parse(String text) {
        int position = -1;
        try {
            var offsets = new ArrayList<Integer>();
            var explicitStarts = new ArrayList<Boolean>();
            for (var event : parser().parse(new StringReader(text))) {
                if (event instanceof DocumentStartEvent start) {
                    position++;
                    // A null/empty document's root mark can point at the NEXT document.
                    // Its own document-start event is the reliable member provenance frame.
                    offsets.add(text.offsetByCodePoints(0, start.getStartMark().getIndex()));
                    explicitStarts.add(start.getExplicit());
                    if (start.getVersion() != null || (start.getTags() != null && !start.getTags().isEmpty()))
                        throw new UnsupportedPolicy("YAML directives are unsupported");
                }
                if (event instanceof AliasEvent) throw new UnsupportedPolicy("YAML aliases are unsupported");
                String tag = event instanceof ScalarEvent scalar ? scalar.getTag()
                        : event instanceof CollectionStartEvent collection ? collection.getTag() : null;
                if (tag != null && (!tag.startsWith("tag:yaml.org,2002:")
                        || !SAFE_TAGS.contains(tag.substring("tag:yaml.org,2002:".length()))))
                    throw new UnsupportedPolicy("Unsupported YAML tags (custom/unknown, timestamp, binary/pairs)");
            }
            var result = new ArrayList<Document>();
            position = 0;
            for (Object value : parser().loadAll(text)) {
                result.add(new Document(value, offsets.get(position), explicitStarts.get(position)));
                position++;
            }
            return List.copyOf(result);
        } catch (RuntimeException exception) {
            throw new InvalidYaml(Math.max(0, position), exception);
        }
    }
    static boolean supportedMediaType(String mediaType) { return mediaType.equalsIgnoreCase("application/yaml"); }
}
