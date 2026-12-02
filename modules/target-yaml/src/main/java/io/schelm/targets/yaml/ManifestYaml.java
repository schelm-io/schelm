// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets.yaml;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.AnchorNode;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeId;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;
import org.yaml.snakeyaml.resolver.Resolver;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Shared deployment-output presentation. Does not parse embedded String data. */
public final class ManifestYaml {
    private static final Pattern PLAIN_KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_./-]*");
    private ManifestYaml() {}

    public static String dump(Object document) { return dumpAll(List.of(document)); }

    public static String dumpAll(List<?> documents) {
        return emit(documents, false);
    }

    // Ownership retains its established rejection of non-printable String data.
    static String dumpOwnership(List<?> documents) { return emit(documents, true); }

    private static String emit(List<?> documents, boolean ownership) {
        var options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setSplitLines(false);
        options.setExplicitStart(true);
        // A real document end protects terminal block LF from consumers that
        // trim whitespace around stream members (including kubeconform).
        options.setExplicitEnd(true);
        options.setNonPrintableStyle(ownership ? DumperOptions.NonPrintableStyle.BINARY : DumperOptions.NonPrintableStyle.ESCAPE);
        // String values are quoted unless LF content is suitable for a literal block.
        // Mapping keys use a conservative plain subset;
        // SnakeYAML alone misses Kubernetes' 0o10 and y/n implicit resolutions.
        var keyResolver = new Resolver();
        var representer = new Representer(options) {
            {
                // Groovy GString is a CharSequence; deployment data remains text.
                multiRepresenters.put(CharSequence.class, data -> {
                    String value = data.toString();
                    return representScalar(Tag.STR, value, stringStyle(value));
                });
            }
            @Override protected Node representScalar(Tag tag, String value, DumperOptions.ScalarStyle style) {
                return super.representScalar(tag, value,
                        Tag.STR.equals(tag) ? stringStyle(value) : style);
            }
            @Override protected Node representSequence(Tag tag, Iterable<?> sequence, DumperOptions.FlowStyle style) {
                Object identity = objectToRepresent;
                var node = (SequenceNode) super.representSequence(tag, sequence, style);
                node.getValue().forEach(ManifestYaml::rejectCycle);
                representedObjects.remove(identity);
                return node;
            }
            @Override protected Node representMapping(Tag tag, Map<?, ?> mapping, DumperOptions.FlowStyle style) {
                Object identity = objectToRepresent;
                var node = (MappingNode) super.representMapping(tag, mapping, style);
                var tuples = node.getValue();
                for (int index = 0; index < tuples.size(); index++) {
                    var tuple = tuples.get(index);
                    rejectCycle(tuple.getKeyNode());
                    rejectCycle(tuple.getValueNode());
                    if (tuple.getKeyNode() instanceof ScalarNode key && Tag.STR.equals(key.getTag())) {
                        var keyStyle = PLAIN_KEY.matcher(key.getValue()).matches()
                            && !key.getValue().equalsIgnoreCase("y") && !key.getValue().equalsIgnoreCase("n")
                            && Tag.STR.equals(keyResolver.resolve(NodeId.scalar, key.getValue(), true))
                                ? DumperOptions.ScalarStyle.PLAIN : DumperOptions.ScalarStyle.DOUBLE_QUOTED;
                        var plain = new ScalarNode(key.getTag(), key.getValue(), key.getStartMark(), key.getEndMark(),
                                keyStyle);
                        tuples.set(index, new NodeTuple(plain, tuple.getValueNode()));
                    }
                }
                // Shared acyclic subtrees are values, not YAML alias instructions.
                representedObjects.remove(identity);
                return node;
            }
        };
        return new Yaml(representer, options).dumpAll(documents.iterator());
    }

    private static void rejectCycle(Node node) {
        if (node instanceof AnchorNode)
            throw new IllegalArgumentException("Cyclic deployment data cannot be emitted without YAML aliases");
    }

    private static DumperOptions.ScalarStyle stringStyle(String value) {
        // YAML normalizes non-LF line breaks in blocks. Keep these, tabs and
        // controls escaped. SnakeYAML additionally falls back to quotes for
        // layout it cannot safely represent (e.g. trailing spaces).
        boolean literal = value.indexOf('\n') >= 0 && value.codePoints().allMatch(code ->
                code == '\n' || (code >= 0x20 && !(code >= 0x7f && code <= 0x9f)
                        && code != 0x2028 && code != 0x2029));
        return literal ? DumperOptions.ScalarStyle.LITERAL : DumperOptions.ScalarStyle.DOUBLE_QUOTED;
    }
}
