// SPDX-License-Identifier: Apache-2.0
package example.supplier

import io.schelm.renderexec.RenderExecutor
import io.schelm.renderplan.*
import io.schelm.renderscript.*
import spock.lang.Specification
import java.nio.file.Path

class SupplierRenderSourceSpec extends Specification {
    def 'behavior compiles original source through production semantics with fresh Scripts and Bindings'() {
        given:
        // Neither validation output nor render SourceSet output belongs to this test classpath.
        assert getClass().classLoader.getResource('example/render/SupplierPrefix.class') == null
        assert getClass().classLoader.getResource('Adhoc.class') == null
        Path source = Path.of(System.getProperty('schelm.renderSources'))
        def renderer = new GroovyScriptRenderer(getClass().classLoader, new TargetCatalog([]), ['SupplierPrefix.groovy'])
        def root = new InputRoot('original-supplier', source)
        def selected = ['10-supplier.render.groovy', '20-independent.render.groovy']
        def prepared = new RenderPlanner(new RendererCatalog([
            new RendererCatalog.Registration('supplier', ['.render.groovy'], renderer)
        ])).plan(selected.collect { new SourceSelection(root, it) }).prepare()
        def records = []
        def values = [testRecorder: records]

        when:
        // Test-local preparation reuse is limited to the same captured source/helper/context.
        def first = new RenderExecutor().execute(prepared, values)
        def second = new RenderExecutor().execute(prepared, values)

        then:
        first.contributions().empty && second.contributions().empty
        records.size() == 4
        records*.prefix == ['external-producer'] * 4
        records*.message == ['supplier/private-leaf'] * 4
        records*.view*.value == ['source'] * 4
        records*.script.toSet().size() == 4
        records.every { it.script instanceof RenderScript }
        !values.containsKey('assigned')
        !records[0].view.class.is(records[1].view.class)
        records[0].view.class.is(records[2].view.class)
        getClass().classLoader.getResource('example/render/SupplierPrefix.class') == null
        getClass().classLoader.getResource('Adhoc.class') == null
    }
}
