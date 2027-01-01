// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Decoded Application inputs in broad-to-narrow default order and their checkout origins. */
public record ScopedApplication(List<Yaml> defaults, Yaml service, String managedVersion) {
    public ScopedApplication(List<Yaml> defaults, Yaml service) {
        this(defaults, service, null);
    }

    public ScopedApplication {
        defaults = List.copyOf(defaults);
        if (defaults.isEmpty() && managedVersion == null)
            throw new IllegalArgumentException("Scoped Application requires defaults or a managed version");
        if (managedVersion != null && managedVersion.isBlank())
            throw new IllegalArgumentException("Managed Application version must be nonempty");
        Objects.requireNonNull(service);
    }

    public record Yaml(Path source, String declaration, Map<?, ?> body) {
        public Yaml {
            // Reservation applies to root commands. Keep their set stable until construction.
            body = Collections.unmodifiableMap(new LinkedHashMap<>(body));
        }
    }
}
