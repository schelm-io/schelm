// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer;

import com.blackbuild.klum.ast.DSL;
import com.blackbuild.klum.ast.runtime.KlumFactory;
import io.schelm.api.Application;
import io.schelm.api.Environment;
import io.schelm.api.PackageMetadata;
import io.schelm.artifact.*;
import io.schelm.distribution.ProductDescriptor;
import io.schelm.renderscript.*;
import io.schelm.runtime.PackageRendererLoader;
import io.schelm.targets.TargetResource;
import io.schelm.targets.yaml.*;
import java.lang.reflect.Modifier;
import java.nio.file.*;
import java.util.*;
import java.util.stream.IntStream;

/** Fixed host implementation: exact declared target factories, authoritative Scripts and one checked YAML bundle. */
public final class ScriptPackageRenderer implements ApplicationPackageRenderer {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ScriptPackageRenderer.class);
    private final ProductDescriptor descriptor;
    private final Path owner;
    private final ClassLoader loader;
    private final List<TargetCatalog.Registration<?>> registrations;
    private final TargetYamlBackend backend = new TargetYamlBackend();
    private final Map<KubernetesDuplicateCheck.GroupKind, KubernetesDuplicateCheck.Scope> scopes;

    public ScriptPackageRenderer(ProductDescriptor descriptor, Path owner, ClassLoader loader) {
        this.descriptor = Objects.requireNonNull(descriptor);
        this.owner = Objects.requireNonNull(owner, "declared targets artifact");
        this.loader = Objects.requireNonNull(loader);
        if (!descriptor.scriptRenderer()) throw new IllegalArgumentException("Script renderer was not selected");
        List<TargetCatalog.Registration<?>> registrations = new ArrayList<>();
        var declaredScopes = new LinkedHashMap<KubernetesDuplicateCheck.GroupKind, KubernetesDuplicateCheck.Scope>();
        for (String name : descriptor.targetTypes()) {
            try {
                Class<?> type = Class.forName(name, false, loader);
                PackageRendererLoader.requireRootSource(type, owner, "targetsJar");
                if (type.getAnnotation(DSL.class) == null || Modifier.isAbstract(type.getModifiers()) || type.isInterface())
                    throw new IllegalArgumentException("Declared Script target must be a concrete Klum Schema: " + name);
                TargetResource resource = type.getAnnotation(TargetResource.class);
                if (resource == null) throw new IllegalArgumentException("Declared Script target needs TargetResource GVK metadata: " + name);
                if (!resource.apiVersion().matches("(?:[a-z0-9.-]+/)?[A-Za-z0-9]+") || resource.kind().isBlank())
                    throw new IllegalArgumentException("Invalid TargetResource GVK metadata: " + name);
                Object factory = type.getField("Create").get(null);
                if (!(factory instanceof KlumFactory.Unkeyed<?> unkeyed) || unkeyed.getModelType() != type)
                    throw new IllegalArgumentException("Declared Script target needs its exact public unkeyed Create factory: " + name);
                registrations.add(registration(type, unkeyed, backend));
                String group = resource.apiVersion().contains("/") ? resource.apiVersion().split("/", 2)[0] : "";
                var key = new KubernetesDuplicateCheck.GroupKind(group, resource.kind());
                var scope = KubernetesDuplicateCheck.Scope.valueOf(resource.scope().name());
                var previous = declaredScopes.putIfAbsent(key, scope);
                if (previous != null && previous != scope)
                    throw new IllegalArgumentException("Conflicting target-owned resource scopes for " + key);
            } catch (ReflectiveOperationException | LinkageError failure) {
                throw new IllegalArgumentException("Cannot register declared Script target: " + name, failure);
            }
        }
        new TargetCatalog(registrations); // validates duplicate registrations early
        this.registrations = List.copyOf(registrations);
        scopes = Map.copyOf(declaredScopes);
    }
    private static <T> TargetCatalog.Registration<T> registration(Class<T> type, KlumFactory.Unkeyed<?> factory,
                                                                  TargetYamlBackend backend) {
        return new TargetCatalog.Registration<>(type, body -> type.cast(factory.With(body)), backend::render);
    }
    @Override public RenderOutput render(PackageMetadata metadata, Environment environment, Application application,
                                         PackageRenderContext context) {
        LOG.debug("Rendering application package");
        try {
            if (context.classLoader() != loader || !Files.isSameFile(owner, context.targetArtifact()))
                throw new IllegalArgumentException("Script renderer must use the selected Package loader and targets artifact");
            for (Class<?> type : List.of(application.getClass(), environment.getClass(), RenderScript.class))
                if (Class.forName(type.getName(), false, loader) != type)
                    throw new IllegalArgumentException("Package/target class identity mismatch: " + type.getName());
        } catch (ReflectiveOperationException | java.io.IOException failure) {
            throw new IllegalArgumentException("Cannot verify selected Script renderer identities", failure);
        }
        // Scopes of resources written as trees are declared by their Scripts; they join the target-owned ones.
        var effective = new LinkedHashMap<>(scopes);
        var targets = new TargetCatalog(registrations, (tree, scope) -> {
            var key = treeKey(tree);
            var declared = KubernetesDuplicateCheck.Scope.valueOf(scope.name());
            var previous = effective.putIfAbsent(key, declared);
            if (previous != null && previous != declared)
                throw new IllegalArgumentException("Conflicting resource scopes for " + key + ": " + previous + " and " + declared);
            return backend.renderTree(tree);
        });
        var ledger = PackageScripts.execute(context, targets, Map.of("metadata", metadata, "environment", environment, "model", application));
        if (ledger.contributions().isEmpty()) throw new IllegalArgumentException("Selected Package Scripts produced no YAML contributions");
        var positions = IntStream.range(0, ledger.contributions().size()).boxed().toList();
        return new RenderOutput(ledger,
                List.of(ArtifactFinalizer.Assignment.bundle(descriptor.scriptBundle(), positions, new YamlBundle())),
                List.of(new ArtifactChecks.Request<>(new KubernetesDuplicateCheck(),
                        new KubernetesDuplicateCheck.Inputs(effective, context.defaultNamespace()))));
    }
    private static KubernetesDuplicateCheck.GroupKind treeKey(Map<String, Object> tree) {
        if (!(tree.get("apiVersion") instanceof String version) || !version.matches("(?:[a-z0-9.-]+/)?[A-Za-z0-9]+")
                || !(tree.get("kind") instanceof String kind) || kind.isBlank())
            throw new IllegalArgumentException("A tree resource needs string apiVersion and kind");
        return new KubernetesDuplicateCheck.GroupKind(version.contains("/") ? version.split("/", 2)[0] : "", kind);
    }
}
