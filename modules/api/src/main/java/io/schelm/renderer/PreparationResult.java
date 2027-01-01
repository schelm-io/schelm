// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer;

import io.schelm.renderexec.PreparedValues;
import java.util.Objects;

/** The prepared view and its checked initial Shared Values for one render invocation. */
public record PreparationResult(Object view, PreparedValues values) {
    public PreparationResult {
        Objects.requireNonNull(view, "prepared view");
        Objects.requireNonNull(values, "prepared values");
    }
}
