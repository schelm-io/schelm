// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderplan;

import java.util.List;

/** Available only after every entry has prepared. Containers/inputs are immutable, units are renderer-owned. */
public final class PreparedPlan {
    public record Entry(String rendererId, InputSnapshot input, List<InputSnapshot> dependencies,
                        FileRenderer.PreparedUnit unit) {
        public Entry { dependencies = List.copyOf(dependencies); }
    }

    private final List<Entry> entries;

    PreparedPlan(List<Entry> entries) { this.entries = List.copyOf(entries); }

    public List<Entry> entries() { return entries; }
}
