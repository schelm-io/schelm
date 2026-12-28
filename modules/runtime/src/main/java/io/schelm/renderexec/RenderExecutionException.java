// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import io.schelm.renderplan.SourceIdentity;

/** Execution failure with original cause and the most specific known frame. */
public final class RenderExecutionException extends RuntimeException {
    public enum Phase { EXECUTION, INSTANTIATION, DECLARATION, SCRIPT, FACTORY, BACKEND, SHARED }
    /** Origin of a declared or registered Shared Value. */
    public sealed interface ValueOrigin permits EntryOrigin, PreparationOrigin {}

    public record PreparationOrigin(String packageId, String preparer, String relationship) implements ValueOrigin {
        @Override public String toString() {
            return "Package '" + packageId + "', preparer '" + preparer + "', " + relationship;
        }
    }

    /** Actual selected source and its zero-based position in the final plan. */
    public record EntryOrigin(SourceIdentity source, String rendererId, int position) implements ValueOrigin {
        @Override public String toString() {
            return "renderer '" + rendererId + "', " + source + ", entry " + position;
        }
    }

    private final Phase phase;
    private final SourceIdentity source;
    private final String rendererId;
    private final int entryPosition;
    private final Integer rootPosition;
    private final String targetType;

    RenderExecutionException(Phase phase, EntryOrigin origin, Integer rootPosition,
                             String targetType, Throwable cause) {
        super(phase + ": renderer '" + origin.rendererId() + "', "
            + origin.source() + ", entry " + origin.position()
            + (rootPosition == null ? "" : ", root " + rootPosition + " (" + targetType + ")"), cause);
        this.phase = phase;
        source = origin.source();
        rendererId = origin.rendererId();
        entryPosition = origin.position();
        this.rootPosition = rootPosition;
        this.targetType = targetType;
    }
    public Phase phase() { return phase; }
    public SourceIdentity source() { return source; }
    public String rendererId() { return rendererId; }
    public int entryPosition() { return entryPosition; }
    public Integer rootPosition() { return rootPosition; }
    public String targetType() { return targetType; }
}
