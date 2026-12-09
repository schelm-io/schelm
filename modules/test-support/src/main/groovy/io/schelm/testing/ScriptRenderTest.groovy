// SPDX-License-Identifier: Apache-2.0
package io.schelm.testing

import com.blackbuild.klum.ast.runtime.KlumFactory
import io.schelm.artifact.*
import io.schelm.postprocess.ContributionProcessor
import io.schelm.postprocess.RenderPipeline
import io.schelm.renderer.RenderOutput
import io.schelm.renderexec.RenderExecutor
import io.schelm.renderplan.*
import io.schelm.renderscript.*
import io.schelm.runtime.PackageRendererLoader
import io.schelm.targets.TargetResource
import io.schelm.targets.yaml.*

import java.nio.file.Path

/** Explicit single-artifact Supplier catalog. No completed Package/root admission is claimed. */
final class ScriptRenderTest {
    private final ClassLoader loader
    private final TargetCatalog targets
    private final Map scopes
    // Tree scope declarations of the invocation running on this thread, as production keeps them per render.
    private final ThreadLocal<Map> treeScopes = new ThreadLocal<>()

    ScriptRenderTest(ClassLoader loader, Path targetArtifact, List<Class<?>> types) {
        this.loader = Objects.requireNonNull(loader)
        def backend = new TargetYamlBackend()
        def declaredScopes = [:]
        def registrations = List.copyOf(types).collect { type ->
            PackageRendererLoader.requireRootSource(type, targetArtifact, 'fixture targets')
            if (!Class.forName(type.name, false, loader).is(type))
                throw new IllegalArgumentException("Target class identity mismatch: ${type.name}")
            def factory = type.getField('Create').get(null)
            if (!(factory instanceof KlumFactory.Unkeyed) || !factory.modelType.is(type))
                throw new IllegalArgumentException("Target needs its exact public unkeyed factory: ${type.name}")
            def resource = type.getAnnotation(TargetResource)
            if (resource == null)
                throw new IllegalArgumentException("Target needs TargetResource metadata: ${type.name}")
            String group = resource.apiVersion().contains('/') ? resource.apiVersion().split('/')[0] : ''
            def gk = new KubernetesDuplicateCheck.GroupKind(group, resource.kind())
            def scope = KubernetesDuplicateCheck.Scope.valueOf(resource.scope().name())
            if (declaredScopes.containsKey(gk) && declaredScopes[gk] != scope)
                throw new IllegalArgumentException("Conflicting scopes for $gk")
            declaredScopes[gk] = scope
            new TargetCatalog.Registration(type, { body -> factory.With(body) }, backend.&render)
        }
        scopes = Map.copyOf(declaredScopes)
        // Tree-written resources declare their scope when rendered; the declarations join the target-owned ones.
        targets = new TargetCatalog(registrations, { Map tree, TargetResource.Scope scope ->
            def kind = io.schelm.targets.TreeBuilder.kindOf(tree)
            def gk = new KubernetesDuplicateCheck.GroupKind(kind.group(), kind.kind())
            def declared = KubernetesDuplicateCheck.Scope.valueOf(scope.name())
            def current = treeScopes.get()
            if (current == null) throw new IllegalStateException('Tree resources render only inside PreparedRender.render')
            def previous = scopes.containsKey(gk) ? scopes[gk] : current.putIfAbsent(gk, declared)
            if (previous != null && previous != declared)
                throw new IllegalArgumentException("Conflicting resource scopes for $kind")
            backend.renderTree(tree)
        } as TargetCatalog.Trees)
    }

    /** Capture original selected bytes/helpers now. Reuse is explicitly owned by this caller. */
    PreparedRender prepare(InputRoot root, List<String> entries, List<String> helpers) {
        def frontend = new GroovyScriptRenderer(loader, targets, helpers)
        def planner = new RenderPlanner(new RendererCatalog([
            new RendererCatalog.Registration('groovy-script', ['.render.groovy'], frontend)]))
        new PreparedRender(planner.plan(entries.collect { new SourceSelection(root, it) }).prepare(), scopes, treeScopes)
    }

    /** Immutable pairing of captured production units and their target-owned required-check context. */
    static final class PreparedRender {
        private final PreparedPlan plan
        private final Map scopes
        private final ThreadLocal<Map> treeScopes

        private PreparedRender(PreparedPlan plan, Map scopes, ThreadLocal<Map> treeScopes) {
            this.plan = plan
            this.scopes = Map.copyOf(scopes)
            this.treeScopes = treeScopes
        }

        /** Fresh production Scripts/Bindings each invocation; required checks cannot be omitted. */
        ArtifactSnapshot render(Map<String, ?> bindings, String bundle, String defaultNamespace,
                                List<ContributionProcessor.Step> operations, List<ContributionProcessor.Step> schelm) {
            def declared = new java.util.concurrent.ConcurrentHashMap()
            treeScopes.set(declared)
            def ledger
            try {
                ledger = new RenderExecutor().execute(plan, bindings)
            } finally {
                treeScopes.remove()
            }
            if (ledger.contributions().isEmpty())
                throw new IllegalArgumentException('Selected Scripts produced no YAML contributions')
            def output = new RenderOutput(ledger,
                [ArtifactFinalizer.Assignment.bundle(bundle, (0..<ledger.contributions().size()).toList(), new YamlBundle())],
                [new ArtifactChecks.Request(new KubernetesDuplicateCheck(),
                    new KubernetesDuplicateCheck.Inputs(scopes + declared, defaultNamespace))])
            RenderPipeline.finish(output, operations, schelm)
        }
    }
}
