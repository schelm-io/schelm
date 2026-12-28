// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import io.schelm.renderexec.RenderExecutionException.EntryOrigin;
import io.schelm.renderexec.RenderExecutionException.ValueOrigin;
import static io.schelm.renderexec.RenderExecutionException.Phase.SHARED;

/** Synchronous shared-value access for one active render entry. */
public final class RunValues {
    private final EntryOrigin origin;
    private final ExecutionFailure failure;
    private volatile RunCatalog catalog;

    RunValues(EntryOrigin origin, ExecutionFailure failure, RunCatalog catalog) {
        this.origin = origin;
        this.failure = failure;
        this.catalog = catalog;
    }

    /** Registers an already constructed, nonnull reference. */
    public <T> void value(RunKey<T> key, T value) {
        access("value", key).value(this, key, value);
    }

    /** Registers and attempts construction immediately. */
    public <T> void eager(RunKey<T> key, RunFactory<? extends T> factory) {
        access("eager", key).factory(this, "eager", key, factory, true);
    }

    /** Registers a factory to be attempted once, on the first read. */
    public <T> void lazy(RunKey<T> key, RunFactory<? extends T> factory) {
        access("lazy", key).factory(this, "lazy", key, factory, false);
    }

    /** Reads the original reference, constructing it on demand if registered as lazy. */
    public <T> T require(RunKey<T> key) {
        return access("require", key).require(this, key);
    }

    EntryOrigin origin() { return origin; }
    void close() { catalog = null; }

    void requireActive() { access("access execution context", null); }

    private RunCatalog access(String operation, RunKey<?> key) {
        RunCatalog active = catalog;
        if (active == null || !active.onOwnerThread()) {
            throw failure.misuse(origin, new SharedValueException(operation, key, origin, null, null,
                active == null ? "Entry access is closed" : "Access requires the execution thread", null));
        }
        return active;
    }

    RenderExecutionException reject(String operation, RunKey<?> key, ValueOrigin registration,
                                    ValueOrigin producer, String reason, Throwable cause) {
        return failure.record(SHARED, origin, null, null, new SharedValueException(operation, key, origin,
            registration, producer, reason, cause));
    }
}
