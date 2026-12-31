// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

/** Process API. Full triggers, publication guarantees and retry rules: docs/reference/exit-status.md. */
public enum ExitStatus {
    SUCCESS(0), INTERNAL(1), USAGE(2), CONFIGURATION(3), INPUT(4), MODEL(5), PACKAGE(6),
    REMOTE(7), TEMPORARY(8), RENDER(9), CHECK(10), OUTPUT(11), INTERRUPTED(12),
    INCOMPLETE(13), PARTIAL(14),
    PUBLICATION(20), COMMITTED_CLEANUP(21);

    private final int code;
    ExitStatus(int code) { this.code = code; }
    public int code() { return code; }
}
