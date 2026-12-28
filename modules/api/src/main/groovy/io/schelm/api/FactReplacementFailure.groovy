// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

/** A stage document's explicit replacement did not match the shared inventory. */
final class FactReplacementFailure extends IllegalArgumentException {
    final String key
    final String origin
    final String sharedOrigin

    FactReplacementFailure(String reason, String key, String origin, String sharedOrigin = null) {
        super(reason)
        this.key = key
        this.origin = origin
        this.sharedOrigin = sharedOrigin
    }
}
