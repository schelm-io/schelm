// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import io.schelm.renderexec.RenderExecutionException.EntryOrigin;
import io.schelm.renderexec.RenderExecutionException.ValueOrigin;
/** Provenance for an invalid shared-value operation. Type names are diagnostic strings. */
public final class SharedValueException extends IllegalStateException {
    private final String operation;
    private final String keyName;
    private final String typeName;
    private final EntryOrigin requester;
    private final ValueOrigin registration;
    private final ValueOrigin producer;

    SharedValueException(String operation, RunKey<?> key, EntryOrigin requester, ValueOrigin registration,
                         ValueOrigin producer, String detail, Throwable cause) {
        super(operation + describe(key) + " at " + requester
            + (registration == null ? "" : "; registered at " + registration)
            + (producer == null ? "" : "; producer " + producer) + ": " + detail, cause);
        this.operation = operation;
        this.keyName = key == null ? null : key.name();
        this.typeName = key == null || key.type() == null ? null : key.type().getName();
        this.requester = requester;
        this.registration = registration;
        this.producer = producer;
    }

    private static String describe(RunKey<?> key) {
        return key == null ? "" : " '" + key.name() + "' (" + (key.type() == null ? "<null>" : key.type().getName()) + ")";
    }

    public String operation() { return operation; }
    public String keyName() { return keyName; }
    public String typeName() { return typeName; }
    public EntryOrigin requester() { return requester; }
    public ValueOrigin registration() { return registration; }
    public ValueOrigin producer() { return producer; }
}
