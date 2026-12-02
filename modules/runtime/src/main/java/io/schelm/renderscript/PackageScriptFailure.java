// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

/** Owned Package Script context wrapper; preserves the original planning/execution failure. */
public final class PackageScriptFailure extends IllegalArgumentException {
    public PackageScriptFailure(String selection, Throwable cause) {
        super("Package Scripts from " + selection, cause);
    }
}
