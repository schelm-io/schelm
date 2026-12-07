// SPDX-License-Identifier: Apache-2.0
package bindingplayground

import io.schelm.renderexec.RenderExecutionException
import io.schelm.renderexec.RenderExecutor
import io.schelm.renderplan.InputRoot
import io.schelm.renderplan.RenderPlanner
import io.schelm.renderplan.RendererCatalog
import io.schelm.renderplan.SourceSelection
import io.schelm.renderscript.GroovyScriptRenderer
import io.schelm.renderscript.TargetCatalog

import java.nio.file.Path

class BindingProbe {
    static void main(String[] args) {
        PlaygroundModel model = PlaygroundModel.Create.With { version '1.2.3' }
        Endpoint primary = new Endpoint('primary')
        Endpoint fallback = new Endpoint('fallback')
        List<String> events = []
        List<SupplierView> observed = []
        Map binding = [model: model, primary: primary, fallback: fallback, events: events, observed: observed]

        assert !SupplierPlan.DEFAULT_ENDPOINT.equals(SupplierPlan.FALLBACK_ENDPOINT)
        assert SupplierPlan.DEFAULT_ENDPOINT.type().is(Endpoint)
        assert SupplierPlan.FALLBACK_ENDPOINT.type().is(Endpoint)
        assert SupplierPlan.requires() == [SupplierPlan.DEFAULT_ENDPOINT, SupplierPlan.FALLBACK_ENDPOINT] as Set

        def root = new InputRoot('playground', Path.of(args[0]))
        def renderer = new GroovyScriptRenderer(BindingProbe.classLoader, new TargetCatalog([]), [])
        def catalog = new RendererCatalog([new RendererCatalog.Registration('groovy', ['.render.groovy'], renderer)])
        def planner = new RenderPlanner(catalog)
        def explicit = execute(planner, root, binding, ['facts', 'explicit', 'application'])
        assert events == ['facts:provides', 'supplier:provides', 'supplier:requires', 'application:requires',
                          'facts:body', 'supplier:body', 'application:body']
        def factory = execute(planner, root, binding, ['facts', 'factory', 'application'])
        assert events == ['facts:provides', 'supplier:provides', 'supplier:requires', 'application:requires',
                          'facts:body', 'supplier:body', 'application:body']
        def local = execute(planner, root, binding, ['facts', 'local'])
        assert events == ['facts:provides', 'local:requires', 'facts:body', 'local:body']

        [explicit, factory, local, new SupplierView(model, primary, fallback)].each { SupplierView view ->
            assert view.model.is(model) && view.primary.is(primary) && view.fallback.is(fallback)
            assert view.route == '1.2.3/primary/fallback'
        }
        assert !explicit.is(factory) && !factory.is(local)

        try {
            execute(planner, root, binding, ['facts', 'local', 'application'])
            throw new AssertionError('local construction unexpectedly provided the Supplier view')
        } catch (RenderExecutionException failure) {
            assert failure.phase() == RenderExecutionException.Phase.DECLARATION
            assert failure.cause.message.contains('Missing declared provider')
            assert failure.cause.message.contains(SupplierPlan.VIEW.name())
            assert events == ['facts:provides', 'local:requires', 'application:requires']
            assert observed.empty
        }
        try {
            execute(planner, root, binding, ['facts', 'local', 'unregistered'])
            throw new AssertionError('local body unexpectedly registered the Supplier view')
        } catch (RenderExecutionException failure) {
            assert failure.phase() == RenderExecutionException.Phase.SHARED
            assert failure.cause.message.contains('Value is unregistered')
            assert failure.cause.message.contains(SupplierPlan.VIEW.name())
            assert events == ['facts:provides', 'local:requires', 'facts:body', 'local:body', 'unregistered:body']
            assert observed.size() == 1
        }
        println 'Supplier/Application declaration, publication and local construction comparisons passed.'
    }

    private static SupplierView execute(RenderPlanner planner, InputRoot root, Map binding, List<String> entries) {
        binding.events.clear()
        binding.observed.clear()
        def plan = planner.plan(entries.collect { new SourceSelection(root, it + '.render.groovy') }).prepare()
        new RenderExecutor().execute(plan, binding)
        assert binding.observed.size() == 1
        binding.observed.first() as SupplierView
    }
}
