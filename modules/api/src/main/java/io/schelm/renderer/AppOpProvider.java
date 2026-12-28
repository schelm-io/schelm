// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer;

import io.schelm.renderexec.PreparedValues;
import java.util.List;

/** Explicit provision route for custom prepared AppOp implementations. */
public interface AppOpProvider {
    List<PreparedValues.Value> providedViews();
}
