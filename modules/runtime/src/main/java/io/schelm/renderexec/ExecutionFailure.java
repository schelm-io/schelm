// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import io.schelm.renderexec.RenderExecutionException.EntryOrigin;
import static io.schelm.renderexec.RenderExecutionException.Phase.SHARED;

/** The only part of a run touched by rejected calls from other threads. */
final class ExecutionFailure {
    private RenderExecutionException first;
    private EntryOrigin active;
    private boolean closed;

    synchronized RenderExecutionException record(RenderExecutionException.Phase phase, EntryOrigin origin,
                                                  Integer root, String targetType, Throwable cause) {
        if (first == null) first = new RenderExecutionException(phase, origin, root, targetType, cause);
        return first;
    }

    synchronized void active(EntryOrigin origin) { active = origin; }

    synchronized RuntimeException misuse(EntryOrigin origin, SharedValueException cause) {
        if (closed) return new IllegalStateException("Render execution is closed", cause);
        return record(SHARED, active == null ? origin : active, null, null, cause);
    }

    synchronized void verifySuccess() {
        if (first != null) throw first;
    }

    synchronized void complete() {
        verifySuccess();
        close();
    }

    synchronized void close() {
        closed = true;
        first = null;
        active = null;
    }
}
