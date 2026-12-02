// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderplan;

/** A diagnostic retaining the failing phase and original cause. */
public final class RenderPlanException extends RuntimeException {
    public enum Phase { CATALOG, PLANNING, PREPARATION }

    private final Phase phase;

    RenderPlanException(Phase phase, String message) {
        this(phase, message, null);
    }

    RenderPlanException(Phase phase, String message, Throwable cause) {
        super(phase + ": " + message, cause);
        this.phase = phase;
    }

    public Phase phase() { return phase; }
}
