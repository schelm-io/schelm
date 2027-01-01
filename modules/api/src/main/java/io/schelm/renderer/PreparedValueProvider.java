// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer;

import io.schelm.renderexec.PreparedValues;
import java.util.List;

/** Lets a prepared view provide initial Shared Values explicitly. */
public interface PreparedValueProvider {
    List<PreparedValues.Value> providedValues();
}
