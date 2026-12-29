// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript.fixtures;

import io.schelm.binding.Requires;
import io.schelm.projection.CanvasConstructor;
import io.schelm.renderscript.FromBinding;

/** A finished constructor carrying metadata in the wrong place for Script projection admission. */
public final class MisplacedRequiresCanvas {
    @FromBinding("source")
    private final String source;

    @CanvasConstructor
    public MisplacedRequiresCanvas(@Requires(from = "key") String source) {
        this.source = source;
    }

    public String getSource() {
        return source;
    }
}
