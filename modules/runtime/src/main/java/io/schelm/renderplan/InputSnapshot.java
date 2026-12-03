// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderplan;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Captured input bytes and SHA-256. Byte access is defensive; no filesystem reread. */
public final class InputSnapshot {
    private final SourceIdentity source;
    private final byte[] bytes;
    private final String sha256;

    InputSnapshot(SourceIdentity source, byte[] bytes) {
        this.source = source;
        this.bytes = bytes.clone();
        try {
            sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(this.bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public SourceIdentity source() { return source; }
    public byte[] bytes() { return bytes.clone(); }
    public String sha256() { return sha256; }
}
