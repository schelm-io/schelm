// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.renderexec.ContributionContent;
import groovy.lang.Closure;
import io.schelm.targets.TargetResource;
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
    /** Serializes a built tree and records its declared scope; the host owns both, so Scripts never see a backend. */
    @FunctionalInterface
    public interface Trees {
        /** {@code invocationState} is what the host passed to the executor for this render, possibly null. */
        List<ContributionContent> render(Map<String, Object> tree, TargetResource.Scope scope, Object invocationState) throws Exception;
    }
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
    private final Trees trees;
    public TargetCatalog(List<Registration<?>> registrations) { this(registrations, null); }
    /** Adds tree rendering for resources without a target class; null disables it. */
    public TargetCatalog(List<Registration<?>> registrations, Trees trees) {
        this.trees = trees;
        Map<Class<?>, Registration<?>> byType = new HashMap<>();
        for (var registration : registrations) {
            if (byType.putIfAbsent(registration.type(), registration) != null)
                throw new IllegalArgumentException("Duplicate target registration: " + registration.type().getName());
        }
        this.registrations = Map.copyOf(byType);
    }
    Trees requireTrees() {
        if (trees == null) throw new IllegalStateException("Tree rendering is not enabled for this catalog");
        return trees;
    }
    Registration<?> require(Class<?> type) {
        var registration = registrations.get(type);
        if (registration == null)
            throw new IllegalArgumentException("No factory/backend registration for target " + type.getName()
                + "; only explicitly registered root forms are supported (no inferred keys)");
        return registration;
    }
}
