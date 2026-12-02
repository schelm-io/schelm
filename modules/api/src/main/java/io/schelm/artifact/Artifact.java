// SPDX-License-Identifier: Apache-2.0
package io.schelm.artifact;

import io.schelm.renderexec.ContributionLedger.Origin;
import java.util.List;
import java.util.Objects;

/** Finished text and real known provenance, independent of renderer and target instances. */
public record Artifact(String path, String mediaType, String content, List<Origin> origins,
                       List<OriginSpan> originSpans) {
    public Artifact {
        path = ArtifactPath.normalize(path);
        Objects.requireNonNull(content, "content");
        if (!Objects.requireNonNull(mediaType, "mediaType").matches(
                "[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+"))
            throw new IllegalArgumentException("Expected bare type/subtype media type: " + mediaType);
        origins = List.copyOf(origins);
        originSpans = List.copyOf(originSpans);
        for (OriginSpan span : originSpans) {
            if (span.end() > content.length() || !origins.containsAll(span.origins()))
                throw new IllegalArgumentException("Origin span exceeds content or names an undeclared origin");
        }
    }
    /** Caller-created/changed content: all declared origins apply, without invented precise mapping. */
    public Artifact(String path, String mediaType, String content, List<Origin> origins) {
        this(path, mediaType, content, origins, List.of());
    }
    public List<Origin> originsAt(int offset) {
        var found = originSpans.stream().filter(s -> offset >= s.start() && offset < s.end())
                .flatMap(s -> s.origins().stream()).distinct().toList();
        return found.isEmpty() ? origins : found;
    }
    /** Half-open UTF-16 offsets in final content, never source lines. */
    public record OriginSpan(int start, int end, List<Origin> origins) {
        public OriginSpan {
            if (start < 0 || end < start) throw new IllegalArgumentException("Invalid origin span");
            origins = List.copyOf(origins);
        }
    }
}
