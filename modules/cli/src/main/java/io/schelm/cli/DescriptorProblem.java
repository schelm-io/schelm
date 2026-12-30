// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import java.util.List;

/** Controlled descriptor advice with the original parse/construction failure retained as cause. */
public final class DescriptorProblem extends RuntimeException {
    private final String advice;
    private final boolean unavailable;

    // Only the descriptor projector and other owned CLI boundaries may construct this fact.
    DescriptorProblem(String document, List<String> facts, boolean unavailable, Throwable cause) {
        super("Invalid " + document, cause);
        this.unavailable = unavailable;
        advice = document.replaceAll("[\\p{Cntrl}\\p{Cf}\\p{Zl}\\p{Zp}]", "?") + ": " + String.join("; ", List.copyOf(facts).stream().limit(16).toList());
    }

    public boolean unavailable() { return unavailable; }

    public String advice() { return advice; }
}
