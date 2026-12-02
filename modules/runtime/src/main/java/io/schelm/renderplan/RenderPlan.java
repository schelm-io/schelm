// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderplan;

import java.util.List;

/** Ordered selection, with no captured content or prepared units yet. Created only by RenderPlanner. */
public final class RenderPlan {
    public record Entry(SourceIdentity source, String rendererId) {}

    private final List<Entry> entries;
    final List<RendererCatalog.Registration> renderers;

    RenderPlan(List<Entry> entries, List<RendererCatalog.Registration> renderers) {
        this.entries = List.copyOf(entries);
        this.renderers = List.copyOf(renderers);
    }

    public List<Entry> entries() { return entries; }

    public PreparedPlan prepare() {
        return RenderPlanner.prepare(this);
    }
}
