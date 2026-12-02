// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

import java.io.IOException;

/** Facts from a selected transfer; no CLI or retry policy. HTTP status is retained only for responses. */
public final class PackageTransferException extends IOException {
    public enum Kind { LOCAL_INPUT, ARCHIVE_LIMIT, HTTP_RESPONSE, TIMEOUT, CONNECTION, TLS, BODY, INTERRUPTED }
    private final Kind kind;
    private final Integer httpStatus;
    PackageTransferException(Kind kind, Integer httpStatus, Throwable cause) {
        super("Cannot transfer selected Package", cause);
        this.kind = kind;
        this.httpStatus = httpStatus;
    }
    public Kind kind() { return kind; }
    public Integer httpStatus() { return httpStatus; }
}
