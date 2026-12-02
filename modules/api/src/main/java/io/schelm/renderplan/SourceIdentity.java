// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderplan;

import java.net.URI;

/** Root and normalized '/'-separated path retain selection provenance; URI identifies the real file. */
public record SourceIdentity(InputRoot root, String relativePath, URI uri) {
    @Override
    public String toString() {
        return "root '" + root.id() + "' (" + root.directory().toUri() + ") source '" + relativePath + "' (" + uri + ")";
    }
}
