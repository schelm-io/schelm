// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets.yaml;

import io.schelm.artifact.ArtifactFinalizer;
import io.schelm.renderexec.ContributionContent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Explicit YAML stream concatenation. Retains member text/comments, verifies document values. */
public final class YamlBundle implements ArtifactFinalizer.BundleFormat {
    @Override public ArtifactFinalizer.BundledContent bundle(List<ContributionContent> members) {
        if (members.isEmpty()) throw new IllegalArgumentException("Empty YAML bundle");
        var output = new StringBuilder();
        var ranges = new ArrayList<ArtifactFinalizer.Range>();
        var expected = new ArrayList<Object>();
        for (int index = 0; index < members.size(); index++) {
            var member = members.get(index);
            try {
                if (!YamlDocuments.supportedMediaType(member.mediaType()))
                    throw new IllegalArgumentException("YAML bundle requires application/yaml, got " + member.mediaType());
                var documents = YamlDocuments.parse(member.content());
                if (documents.isEmpty()) throw new IllegalArgumentException("YAML member has no documents");
                documents.forEach(document -> expected.add(document.value()));
                int start = output.length();
                if (!documents.getFirst().explicitStart()) output.append("---\n");
                output.append(member.content());
                if (!member.content().endsWith("\n")) output.append('\n');
                ranges.add(new ArtifactFinalizer.Range(start, output.length()));
            } catch (RuntimeException exception) {
                throw new IllegalArgumentException("Cannot form YAML bundle member " + index, exception);
            }
        }
        var actual = YamlDocuments.parse(output.toString()).stream().map(YamlDocuments.Document::value).toList();
        if (!Objects.equals(expected, actual))
            throw new IllegalArgumentException("YAML document values change at bundle boundaries; supply explicit document endings/newlines");
        return new ArtifactFinalizer.BundledContent("application/yaml", output.toString(), ranges);
    }
}
