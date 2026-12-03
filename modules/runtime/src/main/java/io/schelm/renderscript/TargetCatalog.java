// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.renderexec.ContributionContent;
import groovy.lang.Closure;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Exact-class registration; host adapters call generated public factories, including lifecycle/validation. */
public final class TargetCatalog {
    @FunctionalInterface
    public interface Factory<T> { T create(Closure<?> body) throws Exception; }
    @FunctionalInterface
    public interface Backend<T> { List<ContributionContent> render(T target) throws Exception; }
    public record Registration<T>(Class<T> type, Factory<T> factory, Backend<T> backend) {
        public Registration {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(factory, "factory");
            Objects.requireNonNull(backend, "backend");
        }
        T create(Closure<?> body) throws Exception {
            return type.cast(Objects.requireNonNull(factory.create(body), "Factory returned null"));
        }
        List<ContributionContent> render(Object target) throws Exception { return backend.render(type.cast(target)); }
    }
    private final Map<Class<?>, Registration<?>> registrations;
    public TargetCatalog(List<Registration<?>> registrations) {
        Map<Class<?>, Registration<?>> byType = new HashMap<>();
        for (var registration : registrations) {
            if (byType.putIfAbsent(registration.type(), registration) != null)
                throw new IllegalArgumentException("Duplicate target registration: " + registration.type().getName());
        }
        this.registrations = Map.copyOf(byType);
    }
    Registration<?> require(Class<?> type) {
        var registration = registrations.get(type);
        if (registration == null)
            throw new IllegalArgumentException("No factory/backend registration for target " + type.getName()
                + "; only explicitly registered root forms are supported (no inferred keys)");
        return registration;
    }
}
