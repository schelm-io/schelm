// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import java.io.File;

/** Authored Operations document diagnostics that the CLI can project with bounded paths. */
public final class OperationsSourceFailure extends IllegalArgumentException {
    private final File source;
    private final String member;
    private final File relatedSource;

    public OperationsSourceFailure(File source, String member, String reason) {
        this(source, member, reason, null);
    }

    public OperationsSourceFailure(File source, String member, String reason, File relatedSource) {
        super(reason);
        this.source = source;
        this.member = member;
        this.relatedSource = relatedSource;
    }

    public File source() { return source; }
    public String member() { return member; }
    public File relatedSource() { return relatedSource; }
}
