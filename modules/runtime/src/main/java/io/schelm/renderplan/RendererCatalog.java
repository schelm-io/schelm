// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderplan;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static io.schelm.renderplan.RenderPlanException.Phase.*;

/** Explicit registrations; literal case-sensitive basename suffixes, with no precedence/fallback. */
public final class RendererCatalog {
    public record Registration(String id, List<String> suffixes, FileRenderer renderer) {
        public Registration {
            if (id == null || !id.matches("[a-z][a-z0-9.-]*"))
                throw new RenderPlanException(CATALOG, "Invalid renderer id '" + id + "'");
            suffixes = List.copyOf(suffixes);
            if (suffixes.isEmpty() || suffixes.stream().anyMatch(s -> s.isBlank() || s.contains("/") || s.contains("\\")))
                throw new RenderPlanException(CATALOG, "Renderer '" + id + "' needs nonblank basename suffixes");
            Objects.requireNonNull(renderer, "renderer");
        }

        boolean matches(String basename) {
            return suffixes.stream().anyMatch(basename::endsWith);
        }
    }

    private final Map<String, Registration> registrations;

    public RendererCatalog(List<Registration> registrations) {
        Map<String, Registration> byId = new LinkedHashMap<>();
        for (Registration registration : registrations) {
            if (byId.putIfAbsent(registration.id(), registration) != null)
                throw new RenderPlanException(CATALOG, "Duplicate renderer id '" + registration.id() + "'");
        }
        this.registrations = java.util.Collections.unmodifiableMap(byId);
    }

    // The explicit id validates the same filename rule; it never overrides an ambiguous catalog.
    Registration select(String basename, String requestedId, String origin, boolean required) {
        if (requestedId != null && !registrations.containsKey(requestedId))
            throw new RenderPlanException(PLANNING, origin + ": unknown renderer '" + requestedId + "'; available: " + registrations.keySet());
        List<Registration> matches = registrations.values().stream().filter(r -> r.matches(basename)).toList();
        if (matches.size() > 1)
            throw new RenderPlanException(PLANNING, origin + ": ambiguous filename '" + basename + "'; renderers " + matches.stream().map(Registration::id).toList());
        if (matches.isEmpty()) {
            if (!required) return null;
            throw new RenderPlanException(PLANNING, origin + ": unsupported entry '" + basename + "', renderer '" + requestedId + "'");
        }
        Registration selected = matches.getFirst();
        if (requestedId != null && !requestedId.equals(selected.id()))
            throw new RenderPlanException(PLANNING, origin + ": renderer '" + requestedId + "' does not support '" + basename + "'; filename selects '" + selected.id() + "'");
        return selected;
    }
}
