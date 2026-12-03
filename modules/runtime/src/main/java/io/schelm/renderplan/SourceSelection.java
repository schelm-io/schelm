// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderplan;

import java.util.Objects;

/** Explicit entry, in caller order. A null rendererId requests filename inference. */
public record SourceSelection(InputRoot root, String relativePath, String rendererId) {
    public SourceSelection {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(relativePath, "relativePath");
    }

    public SourceSelection(InputRoot root, String relativePath) {
        this(root, relativePath, null);
    }
}
