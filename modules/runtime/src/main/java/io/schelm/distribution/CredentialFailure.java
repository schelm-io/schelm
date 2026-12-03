// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

/** Owned credential boundary. Causes/suppressed objects are retained, never projected as raw technical text. */
public final class CredentialFailure extends RuntimeException {
    public enum Kind { CONFIGURATION, INPUT, TRANSFER }
    private final Kind kind;
    public CredentialFailure(Kind kind, Throwable cause) {
        super(switch (kind) {
            case CONFIGURATION -> "Invalid repository authentication binding; check scope and exactly one env/file reference per component";
            case INPUT -> "Cannot read repository credentials; check named inputs, access, size and documented content policy";
            case TRANSFER -> "Authenticated Package retrieval failed";
        }, cause);
        this.kind = kind;
    }
    public Kind kind() { return kind; }
}
