// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import java.util.Objects;

/** Finished text, before output naming or bundling. Serialization belongs to the backend. */
public record ContributionContent(String content, String mediaType) {
    public ContributionContent {
        Objects.requireNonNull(content, "content");
        if (Objects.requireNonNull(mediaType, "mediaType").isBlank())
            throw new IllegalArgumentException("mediaType must not be blank");
    }
}
