// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer;

import io.schelm.renderexec.PreparedValues;
import java.util.Objects;

/** Joint view and its checked initial Shared Values for one render invocation. */
public record PreparedAppOp(Object view, PreparedValues values) {
    public PreparedAppOp {
        Objects.requireNonNull(view, "prepared AppOp");
        Objects.requireNonNull(values, "prepared values");
    }
}
